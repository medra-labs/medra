package dev.medra.app.routines

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.medra.app.R
import dev.medra.app.alarm.AlarmFallback
import dev.medra.app.alarm.REARM_ACTIONS
import dev.medra.app.data.Connection
import dev.medra.app.settings.PhonePlanSettings
import java.time.Instant
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * The phone's side of the routines it runs by itself (docs/PLATFORM.md, "How server and phone split one routine"). It
 * reads the plan (`GET /routines/phone-plan`) on a push, when the server is reached, with the background pass, after a
 * restart and after an update, and keeps it. It sets an exact alarm for the next slot; the watchers the routines need are
 * the ones RoutineWatch registers, and each change heard comes here too ([heard]). It checks and runs everything itself,
 * with no network: the checks against the day facts the plan worked out, the steps through [PhoneStepRunner.act], each
 * read back ([asAsked]), and "Al terminar" by the same rule as the server ([restorePlan]). Each run goes to the server's
 * wake log when it can (`POST /routines/phone-runs`, idempotent by its id), and waits on the phone until then.
 */
object PhonePlanRunner {
  private const val PREFS = "medra_phone_plan"
  private const val KEY_PLAN = "plan"
  private const val KEY_DONE = "done"
  private const val KEY_HOLDING = "holding"
  private const val KEY_HOLDS = "holds"
  private const val KEY_RAN = "ran"
  private const val KEY_LAST = "last_event"
  private const val KEY_ENDED = "ended"
  private const val KEY_REPORTS = "reports"
  private const val ALARM = 0x9019
  const val ACTION_SLOT = "dev.medra.app.routines.PLAN_SLOT"
  private const val FLUSH = "medra-phone-runs"
  internal const val JOB = "job"
  internal const val JOB_SLOTS = "slots"
  internal const val JOB_RUN = "run"
  internal const val JOB_RESTORE = "restore"
  internal const val ROUTINE = "routine"
  internal const val TRIGGER = "trigger"
  internal const val AT = "at"

  val settings = PhonePlanSettings()
  private val json = Json { ignoreUnknownKeys = true }
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val state = Mutex()
  private val sending = Mutex()
  private val running = java.util.Collections.synchronizedSet(mutableSetOf<String>())
  private val strings = SetSerializer(String.serializer())
  private val holdsSerializer = MapSerializer(String.serializer(), Hold.serializer())
  private val ranSerializer = MapSerializer(String.serializer(), ListSerializer(String.serializer()))
  private val lastSerializer = MapSerializer(String.serializer(), Long.serializer())

  private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  private fun <T> read(context: Context, key: String, serializer: kotlinx.serialization.KSerializer<T>, empty: T): T =
    prefs(context).getString(key, null)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() } ?: empty

  private fun <T> write(context: Context, key: String, serializer: kotlinx.serialization.KSerializer<T>, value: T) {
    prefs(context).edit().putString(key, json.encodeToString(serializer, value)).apply()
  }

  /** The plan last read, or an empty one before the first read. */
  fun kept(context: Context): Plan = read(context, KEY_PLAN, Plan.serializer(), Plan())

  /** Sets the next slot's alarm from the plan kept and reads the plan again: the app's start. */
  fun start(context: Context) {
    val app = context.applicationContext
    arm(app)
    refreshSoon(app)
  }

  fun refreshSoon(context: Context) {
    val app = context.applicationContext
    scope.launch { runCatching { refresh(app) } }
  }

  /** Reads the plan and follows it; the runs that waited go. False when the server could not be reached. */
  suspend fun refresh(context: Context): Boolean {
    val app = context.applicationContext
    val connection = runCatching { Connection.shared() }.getOrNull() ?: return false
    val millis = settings.fetchTimeoutSeconds * 1000
    val reply = connection.request("GET", phonePlanPath(java.util.Locale.getDefault().language), null, millis, millis) ?: return false
    if (reply.code !in 200..299 || reply.keptAt != null) return false
    val plan = runCatching { json.decodeFromString(Plan.serializer(), reply.body) }.getOrNull() ?: return false
    state.withLock {
      write(app, KEY_PLAN, Plan.serializer(), plan)
      write(app, KEY_DONE, strings, keptDone(plan, read(app, KEY_DONE, strings, emptySet())))
      // A routine the server no longer gives is not ended here any more: the server ended it or took it back.
      write(app, KEY_ENDED, strings, read(app, KEY_ENDED, strings, emptySet()).filter { id -> plan.routines.any { it.id == id } }.toSet())
    }
    arm(app)
    flush(app)
    return true
  }

  // --- slots -------------------------------------------------------------------------------------------------------------

  private fun alarmIntent(context: Context): PendingIntent =
    PendingIntent.getBroadcast(context, ALARM, Intent(context, PhonePlanAlarmReceiver::class.java).setAction(ACTION_SLOT), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

  /** The alarm for the next slot of any routine the phone holds, exact when Android allows it; a slot already due runs now. */
  fun arm(context: Context, nowMillis: Long = System.currentTimeMillis()) {
    val app = context.applicationContext
    val plan = kept(app)
    val done = read(app, KEY_DONE, strings, emptySet())
    if (dueSlots(plan, nowMillis / 1000, done).isNotEmpty()) enqueue(app, workDataOf(JOB to JOB_SLOTS), "slots")
    val am = app.getSystemService(AlarmManager::class.java) ?: return
    val intent = alarmIntent(app)
    val next = nextSlotAt(plan, nowMillis / 1000, done)
    if (next == null) {
      am.cancel(intent)
      return
    }
    runCatching {
      if (AlarmFallback.canExact(app)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next * 1000, intent)
      else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next * 1000, intent)
    }.onFailure { runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next * 1000, intent) } }
  }

  /** The slots due now run, each once, and the next alarm is set. */
  suspend fun runDue(context: Context, nowMillis: Long = System.currentTimeMillis()) {
    val plan = kept(context)
    val due = state.withLock {
      val done = read(context, KEY_DONE, strings, emptySet())
      val found = dueSlots(plan, nowMillis / 1000, done)
      // Written before the run starts, so a cut run never runs this slot again.
      write(context, KEY_DONE, strings, done + found.map { (r, s) -> slotKey(r, s) })
      found
    }
    for ((routine, slot) in due) {
      runRoutine(context, plan, routine, slotTrigger(slot), slot.slot.takeIf { it.length >= 16 }?.substring(11, 16), once = slot.once)
    }
    arm(context)
  }

  // --- changes heard -------------------------------------------------------------------------------------------------

  /** A change the phone heard: each routine it holds whose trigger it fits starts (or its held state ends), in the background. */
  fun heard(context: Context, heard: Heard, atMillis: Long = System.currentTimeMillis()) {
    val app = context.applicationContext
    val plan = kept(app)
    if (plan.routines.isEmpty()) return
    val ended = read(app, KEY_ENDED, strings, emptySet())
    val holding = read(app, KEY_HOLDING, strings, emptySet()).toMutableSet()
    val lasts = read(app, KEY_LAST, lastSerializer, emptyMap()).toMutableMap()
    val now = System.currentTimeMillis()
    for (routine in plan.routines) {
      if (routine.id in ended) continue
      for ((index, trigger) in routine.triggers.withIndex()) {
        if (trigger.str("where") != "phone") continue
        val way = wayOf(trigger, heard) ?: continue
        val key = "${routine.id}|$index"
        if (way == Way.End) {
          if (holding.remove(key) && holding.none { it.startsWith("${routine.id}|") } && routine.restore) {
            enqueue(app, workDataOf(JOB to JOB_RESTORE, ROUTINE to routine.id), "restore-${routine.id}-$now")
          }
          continue
        }
        // Too late (it waited while the phone slept), or a start heard again while its state lasts: nothing starts.
        if (now - atMillis > routine.eventMaxAgeMinutes * 60_000) break
        if (trigger.flag("while")) {
          if (key in holding) break
          holding += key
        }
        val last = lasts[routine.id]
        if (last != null && now - last < routine.cooldownSeconds * 1000) break
        lasts[routine.id] = now
        val detail = detailOf(heard, trigger, plan.textMax)
        enqueue(app, workDataOf(JOB to JOB_RUN, ROUTINE to routine.id, TRIGGER to heardTrigger(heard, detail).toString(), AT to atMillis), "run-${routine.id}-$now")
        break // one start per routine for one change
      }
    }
    write(app, KEY_HOLDING, strings, holding)
    write(app, KEY_LAST, lastSerializer, lasts)
  }

  internal fun enqueue(context: Context, data: androidx.work.Data, name: String) {
    val work = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
    val request = OneTimeWorkRequestBuilder<PhonePlanWorker>()
      .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
      .setInputData(data)
      .build()
    work.enqueueUniqueWork("medra-phone-plan-$name", ExistingWorkPolicy.KEEP, request)
  }

  // --- one run ---------------------------------------------------------------------------------------------------------

  /** Runs [routineId] for a change heard, from the plan kept. */
  suspend fun runHeard(context: Context, routineId: String, trigger: JsonObject, atMillis: Long) {
    val plan = kept(context)
    val routine = plan.routines.firstOrNull { it.id == routineId } ?: return
    runRoutine(context, plan, routine, trigger, null, atMillis = atMillis)
  }

  private fun newId() = "f" + UUID.randomUUID().toString().replace("-", "").take(16)

  /**
   * One run of [routine]: its checks, then its steps (and its fallback once, when a step that fails says so), each read
   * back. Skipped runs are sent back too, with why, as the server logs them.
   */
  suspend fun runRoutine(context: Context, plan: Plan, routine: PlanRoutine, trigger: JsonObject, slotTime: String?, once: Boolean = false, atMillis: Long = System.currentTimeMillis()) {
    val zone = zoneOf(plan)
    val started = System.currentTimeMillis()
    val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(started), zone)
    val today = now.toLocalDate()
    val id = newId()
    suspend fun send(outcome: String, reason: String? = null, steps: List<RanStep> = emptyList(), checked: Checked? = null, ended: Long? = null) =
      queue(context, runReport(id, routine, atMillis, ended, trigger, outcome, reason, steps, checked, plan.text, zone))

    if (routine.id in read(context, KEY_ENDED, strings, emptySet()) || pastUntil(routine, today)) return
    if (!running.add(routine.id)) {
      send("skipped", "still_running")
      return
    }
    try {
      // A slot was already moved out of quiet hours by the server; a change heard in them waits for nothing and is skipped.
      if (trigger.str("kind") == "event" && inQuiet(now.toLocalTime(), routine.quietHours)) {
        send("skipped", "quiet")
        return
      }
      val ranDays = read(context, KEY_RAN, ranSerializer, emptyMap())[routine.id].orEmpty().toSet()
      val facts = FactContext(plan.days, today, now.toLocalTime(), ranToday(routine, today, ranDays))
      val checked = evaluate(routine.onlyIf) { fact, args -> factOf(fact, args, facts) }
      if (checked.state != "holds") {
        send("skipped", if (checked.state == "held") "guard" else "unknown", checked = checked)
        return
      }
      val wakeTime = slotTime ?: "%02d:%02d".format(now.hour, now.minute)
      val detail = trigger.obj("detail")?.mapValues { (it.value as? JsonPrimitive)?.content.orEmpty() }.orEmpty()
      val result = withTimeoutOrNull(settings.runMaxMinutes * 60_000L) { steps(context, routine, id, wakeTime, detail, facts) }
      val (outcome, ran, more) = result ?: Triple("interrupted", emptyList<RanStep>(), Checked("holds"))
      val all = Checked("holds", (checked.unknown + more.unknown).distinct(), (checked.read + more.read).distinct(), checked.seen)
      send(outcome, null, ran, all, System.currentTimeMillis())
      state.withLock {
        val days = read(context, KEY_RAN, ranSerializer, emptyMap()).toMutableMap()
        days[routine.id] = (days[routine.id].orEmpty() + today.toString()).distinct().takeLast(settings.ranDaysKept)
        write(context, KEY_RAN, ranSerializer, days)
        if (once) write(context, KEY_ENDED, strings, read(context, KEY_ENDED, strings, emptySet()) + routine.id)
      }
    } finally {
      running.remove(routine.id)
      flushSoon(context)
    }
  }

  /** The steps of a run, then its fallback when one asks for it: how it ended, each step as it went, and the facts read or not. */
  private suspend fun steps(context: Context, routine: PlanRoutine, runId: String, wakeTime: String, detail: Map<String, String>, facts: FactContext): Triple<String, List<RanStep>, Checked> {
    val reads = mutableMapOf<String, Map<String, JsonElement>>()
    val ran = mutableListOf<RanStep>()
    val unknown = mutableListOf<String>()
    val readOk = mutableListOf<String>()
    var outcome = "done"
    var phase = "steps"
    var list = routine.steps
    var i = 0
    while (i < list.size) {
      val step = list[i]
      val line = step.str("line").orEmpty()
      val own = step.obj("only_if")
      if (own != null) {
        val checked = evaluate(own) { fact, args -> factOf(fact, args, facts) }
        unknown += checked.unknown
        readOk += checked.read
        if (checked.state != "holds") {
          ran += RanStep(line, "skipped", if (checked.state == "held") "guard" else "unknown: " + checked.unknown.joinToString(", "))
          i++
          continue
        }
      }
      val error = one(context, routine, step, "$runId-$phase$i", wakeTime, valuesOf(detail, reads), facts, reads, unknown, readOk)
      ran += RanStep(line, if (error == null) "done" else "failed", error)
      if (error != null) {
        when (step.str("on_fail") ?: "fallback") {
          "continue" -> Unit
          "stop" -> return Triple("error", ran, Checked("holds", unknown.distinct(), readOk.distinct()))
          else -> {
            outcome = "error"
            if (phase == "fallback" || routine.fallback.isEmpty()) return Triple(outcome, ran, Checked("holds", unknown.distinct(), readOk.distinct()))
            phase = "fallback"
            list = routine.fallback
            i = 0
            continue
          }
        }
      }
      i++
    }
    return Triple(outcome, ran, Checked("holds", unknown.distinct(), readOk.distinct()))
  }

  /** One step done and read back, tried again as it says: null when done, else why not. */
  private suspend fun one(
    context: Context,
    routine: PlanRoutine,
    step: JsonObject,
    stepId: String,
    wakeTime: String,
    values: Map<String, String>,
    facts: FactContext,
    reads: MutableMap<String, Map<String, JsonElement>>,
    unknown: MutableList<String>,
    readOk: MutableList<String>,
  ): String? {
    when (step.str("kind")) {
      "wait" -> {
        val seconds = (step["seconds"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
        delay((seconds * 1000).toLong())
        return null
      }
      "read" -> {
        val fact = step.str("fact").orEmpty()
        val got = factOf(fact, step.obj("args"), facts)
        if (got == null) {
          unknown += fact
          return "unknown: $fact"
        }
        readOk += fact
        reads[step.str("keep").orEmpty()] = got
        return null
      }
      "phone" -> Unit
      else -> return "this phone does not run a ${step.str("kind")} step; it is the server's"
    }
    val phoneStep = phoneStepFrom(step, stepId, wakeTime, values) ?: return "this phone does not know that step; update Medra"
    val retries = (step["retries"] as? JsonPrimitive)?.intOrNull ?: 0
    val backoff = (step["backoff_s"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
    var why: String? = null
    for (attempt in 0..retries) {
      if (attempt > 0) delay((backoff * 1000 * (1 shl (attempt - 1))).toLong())
      val answer = runCatching { PhoneStepRunner.act(context, phoneStep) }.getOrElse { failed("${it::class.simpleName}: ${it.message}".take(300)) }
      if (asAsked(phoneStep, answer)) {
        keepHold(context, routine, phoneStep, answer)
        return null
      }
      why = (answer["why"] as? JsonPrimitive)?.content ?: "the phone read back something else"
    }
    return why
  }

  /** A setting changed while the routine's held trigger lasts, for a routine with `restore`, is held for "Al terminar". */
  private suspend fun keepHold(context: Context, routine: PlanRoutine, step: PhoneStep, answer: JsonObject) {
    val setting = settingOf(step) ?: return
    if (!routine.restore) return
    val read = answer["read"]?.jsonObject ?: return
    val before = read["before"] as? JsonPrimitive ?: return
    val value = read["value"] as? JsonPrimitive ?: return
    state.withLock {
      if (read(context, KEY_HOLDING, strings, emptySet()).none { it.startsWith("${routine.id}|") }) return
      write(context, KEY_HOLDS, holdsSerializer, hold(read(context, KEY_HOLDS, holdsSerializer, emptyMap()), setting, routine.id, before, value))
    }
  }

  /** [routineId]'s last held state ended: what goes back ([restorePlan]) is put back, each only while it reads what Medra set. */
  suspend fun restore(context: Context, routineId: String) {
    val back = state.withLock {
      val (left, back) = restorePlan(read(context, KEY_HOLDS, holdsSerializer, emptyMap()), routineId)
      write(context, KEY_HOLDS, holdsSerializer, left)
      back
    }
    for (item in back) runCatching { PhoneStepRunner.act(context, PhoneStep.Restore(newId(), item.setting, item.to, item.unless)) }
  }

  // --- sending the runs --------------------------------------------------------------------------------------------------

  private fun reports(context: Context): Map<String, JsonObject> =
    prefs(context).getString(KEY_REPORTS, null)?.let { text -> runCatching { Json.parseToJsonElement(text).jsonObject.mapValues { it.value.jsonObject } }.getOrNull() } ?: emptyMap()

  private suspend fun queue(context: Context, report: JsonObject) = state.withLock {
    val id = (report["id"] as? JsonPrimitive)?.content ?: return@withLock
    val next = keptAnswers(reports(context), id, report, settings.reportsMax)
    prefs(context).edit().putString(KEY_REPORTS, JsonObject(next).toString()).apply()
  }

  private suspend fun sent(context: Context, id: String) = state.withLock {
    prefs(context).edit().putString(KEY_REPORTS, JsonObject(keptAnswers(reports(context), id, null, settings.reportsMax)).toString()).apply()
  }

  private fun flushSoon(context: Context) {
    scope.launch { if (!flush(context)) later(context) }
  }

  /** Sends every run waiting, oldest first. A run the server refused is not sent again. False when one could not go. */
  suspend fun flush(context: Context): Boolean = sending.withLock {
    val connection = runCatching { Connection.shared() }.getOrNull() ?: return@withLock false
    for ((id, report) in reports(context)) {
      val millis = settings.sendTimeoutSeconds * 1000
      val reply = connection.request("POST", "/routines/phone-runs", report.toString(), millis, millis)
      if (reply == null || reply.code >= 500 || reply.code == 429 || reply.keptAt != null) return@withLock false
      sent(context, id)
    }
    true
  }

  private fun later(context: Context) {
    val work = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
    val request = OneTimeWorkRequestBuilder<PhoneRunsWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
    work.enqueueUniqueWork(FLUSH, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
  }

  /** The notification Android shows while a run works in the background on phones before Android 12. */
  internal fun working(context: Context): Notification {
    if (android.os.Build.VERSION.SDK_INT >= 26) {
      val manager = context.getSystemService(android.app.NotificationManager::class.java)
      if (manager != null && manager.getNotificationChannel(PhoneStepRunner.CHANNEL) == null) {
        manager.createNotificationChannel(android.app.NotificationChannel(PhoneStepRunner.CHANNEL, context.getString(R.string.routine_channel), android.app.NotificationManager.IMPORTANCE_HIGH).apply { description = context.getString(R.string.routine_channel_about) })
      }
    }
    return NotificationCompat.Builder(context, PhoneStepRunner.CHANNEL)
      .setSmallIcon(R.drawable.ic_stat_medra)
      .setContentTitle(context.getString(R.string.routine_running))
      .setSilent(true)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .build()
  }
}

/** Runs a slot, a change heard or a put-back, off the receiver that heard it. */
class PhonePlanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    val app = applicationContext
    runCatching {
      when (inputData.getString(PhonePlanRunner.JOB)) {
        PhonePlanRunner.JOB_SLOTS -> PhonePlanRunner.runDue(app)
        PhonePlanRunner.JOB_RUN -> {
          val routine = inputData.getString(PhonePlanRunner.ROUTINE) ?: return Result.success()
          val trigger = inputData.getString(PhonePlanRunner.TRIGGER)?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() } ?: return Result.success()
          PhonePlanRunner.runHeard(app, routine, trigger, inputData.getLong(PhonePlanRunner.AT, System.currentTimeMillis()))
        }
        PhonePlanRunner.JOB_RESTORE -> inputData.getString(PhonePlanRunner.ROUTINE)?.let { PhonePlanRunner.restore(app, it) }
      }
    }
    return Result.success()
  }

  // Before Android 12 an expedited run works as a foreground service, which shows a quiet notification.
  override suspend fun getForegroundInfo(): ForegroundInfo = ForegroundInfo(0x9020, PhonePlanRunner.working(applicationContext))
}

/** Sends the runs that waited for the network. */
class PhoneRunsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result = if (runCatching { PhonePlanRunner.flush(applicationContext) }.getOrDefault(false)) Result.success() else Result.retry()
}

/** A slot's alarm. Only Medra's own alarm reaches it. */
class PhonePlanAlarmReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != PhonePlanRunner.ACTION_SLOT) return
    PhonePlanRunner.enqueue(context.applicationContext, workDataOf(PhonePlanRunner.JOB to PhonePlanRunner.JOB_SLOTS), "slots")
  }
}

/** After a restart, a clock or zone change, an update, or exact alarms being allowed: the next slot's alarm is set again, and the plan read again. */
class PhonePlanRearmReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action !in REARM_ACTIONS) return
    PhonePlanRunner.arm(context)
    PhonePlanRunner.refreshSoon(context)
  }
}

/** Where the phone reads its plan: in its own language, so the lines its runs bring back to the log are the person's words. */
internal fun phonePlanPath(language: String): String = "/routines/phone-plan?lang=$language"
