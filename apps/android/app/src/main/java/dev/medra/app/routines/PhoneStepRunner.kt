package dev.medra.app.routines

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.medra.app.R
import dev.medra.app.alarm.AlarmFallback
import dev.medra.app.alarm.AlarmRing
import dev.medra.app.data.Connection
import dev.medra.app.phone.CapResult
import dev.medra.app.phone.PhoneSpeech
import dev.medra.app.phone.SpeakRequest
import dev.medra.app.reminders.Reminders
import dev.medra.app.settings.PhoneStepSettings
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * The phone's side of a routine's steps (docs/PLATFORM.md, "Steps on the phone"). The server keeps each step for the phone
 * and pushes "check now"; the phone fetches what waits (`GET /routines/phone-steps`) on a push, when Medra comes to the
 * front or the server is reached again, and with the background pass. It does each step ([PhoneStep]), reads the new
 * state back, and answers `{done, read}` or `{done: false, why}` (`POST /routines/phone-steps/{id}`). A setting's answer
 * carries what it was before, so the server can put it back when the routine ends ([PhoneStep.Restore]). An answer that
 * cannot go waits on the phone and goes at the next check, and the step is not done twice.
 */
object PhoneStepRunner {
  private const val PREFS = "medra_phone_steps"
  private const val KEY_ANSWERS = "answers"
  const val CHANNEL = "routines"
  const val ACTION_DONE = "dev.medra.app.routines.STEP_DONE"
  const val EXTRA_STEP = "step"

  val settings = PhoneStepSettings()
  private val json = Json { ignoreUnknownKeys = true }
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val running = Mutex()

  private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  /** What a phone step needs from Android that this phone has, by the server's names (sent with `POST /routines/grants`). */
  fun grants(context: Context): List<String> {
    val app = context.applicationContext
    val notifications = app.getSystemService(NotificationManager::class.java)
    val power = app.getSystemService(PowerManager::class.java)
    return stepGrants(
      dnd = notifications?.isNotificationPolicyAccessGranted == true,
      exactAlarms = AlarmFallback.canExact(app),
      fullScreen = AlarmFallback.canFullScreen(app),
      notifications = Reminders.canNotify(app),
      batteryExempt = power?.isIgnoringBatteryOptimizations(app.packageName) == true,
    )
  }

  /** Fetches and does what waits, off the caller's thread: a push, Medra in front, the server reached again. */
  fun checkSoon(context: Context) {
    val app = context.applicationContext
    scope.launch { runCatching { check(app) } }
  }

  private fun answers(context: Context): Map<String, JsonObject> =
    prefs(context).getString(KEY_ANSWERS, null)?.let { text ->
      runCatching { Json.parseToJsonElement(text).jsonObject.mapValues { it.value.jsonObject } }.getOrNull()
    } ?: emptyMap()

  private fun keep(context: Context, id: String, answer: JsonObject?) {
    val next = keptAnswers(answers(context), id, answer, settings.answersMax)
    prefs(context).edit().putString(KEY_ANSWERS, JsonObject(next).toString()).apply()
  }

  /** Sends the answers that waited, then fetches what waits and does each, oldest first. */
  suspend fun check(context: Context): Unit = running.withLock {
    val connection = runCatching { Connection.shared() }.getOrNull() ?: return@withLock
    for ((id, answer) in answers(context)) send(context, connection, id, answer)
    val reply = connection.request("GET", "/routines/phone-steps") ?: return@withLock
    if (reply.code !in 200..299 || reply.keptAt != null) return@withLock
    val rows = runCatching { json.parseToJsonElement(reply.body).jsonObject["steps"]?.jsonArray }.getOrNull() ?: return@withLock
    for (row in rows) {
      val id = (row as? JsonObject)?.get("id")?.let { (it as? JsonPrimitive)?.contentOrNull } ?: continue
      if (id in answers(context)) continue
      val step = phoneStepOf(row)
      val answer = if (step == null) failed("this phone does not know that step; update Medra") else runCatching { act(context, step) }.getOrElse { failed("${it::class.simpleName}: ${it.message}".take(300)) }
      keep(context, id, answer)
      send(context, connection, id, answer)
    }
  }

  private suspend fun send(context: Context, connection: Connection, id: String, answer: JsonObject) {
    val millis = settings.sendTimeoutSeconds * 1000
    val reply = connection.request("POST", "/routines/phone-steps/$id", answer.toString(), millis, millis) ?: return
    // Taken, or the server no longer waits for it (404): either way it does not go again.
    if (reply.code in 200..299 || reply.code in 400..499) keep(context, id, null)
  }

  // --- doing ---------------------------------------------------------------------------------------------------------

  /** Does [step] and reads it back. One function over every kind of step. */
  suspend fun act(context: Context, step: PhoneStep): JsonObject {
    val app = context.applicationContext
    return when (step) {
      is PhoneStep.Dnd -> {
        val before = dnd(app) ?: return failed("Medra has no Do not disturb access on this phone")
        setDnd(app, filterFor(step.on))
        read(dnd(app), before)
      }
      is PhoneStep.Ringer -> {
        val before = ringer(app) ?: return failed("this phone has no ringer to set")
        if (step.mode == "silent" && !policy(app)) return failed("silence needs Do not disturb access on this phone")
        setRinger(app, step.mode)
        read(ringer(app), before)
      }
      is PhoneStep.Volume -> {
        val audio = app.getSystemService(AudioManager::class.java) ?: return failed("this phone has no audio to set")
        val stream = streamOf(step.stream)
        val max = audio.getStreamMaxVolume(stream)
        val before = audio.getStreamVolume(stream)
        runCatching { audio.setStreamVolume(stream, indexOf(step.level, max), 0) }.onFailure { return failed("Android did not let Medra change this volume now: ${it.message}".take(300)) }
        done(mapOf("value" to JsonPrimitive(audio.getStreamVolume(stream)), "max" to JsonPrimitive(max), "before" to JsonPrimitive(before)))
      }
      is PhoneStep.Notice -> notice(app, step)
      is PhoneStep.Ring -> {
        if (!AlarmFallback.canExact(app)) return failed("ringing needs exact alarms allowed on this phone")
        val night = AlarmFallback.ROUTINE + step.id
        AlarmFallback.ringNow(app, night, step.label)
        val rang = withTimeoutOrNull(settings.ringReadSeconds * 1000L + 1000) { AlarmRing.ringing.first { it == night } } != null
        if (rang) done(mapOf("ringing" to JsonPrimitive(true))) else failed("the ring did not start", mapOf("ringing" to JsonPrimitive(false)))
      }
      is PhoneStep.Speak -> {
        val language = step.language ?: Locale.getDefault().toLanguageTag()
        val said = withTimeoutOrNull(settings.speakSeconds * 1000L) { PhoneSpeech.speak(app, SpeakRequest(step.text, language, 1f, 1f)) }
        when (said) {
          is CapResult.Done -> done(mapOf("spoken" to JsonPrimitive(true)))
          is CapResult.Failed -> failed(said.message)
          null -> failed("speaking did not end in ${settings.speakSeconds} s")
        }
      }
      is PhoneStep.Restore -> restore(app, step)
    }
  }

  private fun read(value: String?, before: String): JsonObject =
    value?.let { done(mapOf("value" to JsonPrimitive(it), "before" to JsonPrimitive(before))) } ?: failed("the phone could not read it back")

  private fun policy(context: Context) = context.getSystemService(NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true

  private fun dnd(context: Context): String? {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return null
    if (!manager.isNotificationPolicyAccessGranted) return null
    return filterName(manager.currentInterruptionFilter)
  }

  private fun setDnd(context: Context, filter: Int) {
    context.getSystemService(NotificationManager::class.java)?.setInterruptionFilter(filter)
  }

  private fun ringer(context: Context): String? = context.getSystemService(AudioManager::class.java)?.let { ringerName(it.ringerMode) }

  private fun setRinger(context: Context, mode: String) {
    runCatching { context.getSystemService(AudioManager::class.java)?.ringerMode = RINGER.getValue(mode) }
  }

  private fun streamOf(name: String): Int = when (name) {
    "alarm" -> AudioManager.STREAM_ALARM
    "music" -> AudioManager.STREAM_MUSIC
    "ring" -> AudioManager.STREAM_RING
    else -> AudioManager.STREAM_NOTIFICATION
  }

  /** A setting back to what it was, only while it still reads what Medra set; otherwise the person's change stays. */
  private fun restore(context: Context, step: PhoneStep.Restore): JsonObject {
    val audio = context.getSystemService(AudioManager::class.java)
    val current: JsonPrimitive = when {
      step.setting == "dnd" -> JsonPrimitive(dnd(context) ?: return failed("Medra has no Do not disturb access on this phone"))
      step.setting == "ringer" -> JsonPrimitive(ringer(context) ?: return failed("this phone has no ringer to set"))
      else -> JsonPrimitive((audio ?: return failed("this phone has no audio to set")).getStreamVolume(streamOf(step.setting.removePrefix("volume."))))
    }
    if (!stillAsSet(current, step.unless)) return done(mapOf("value" to current, "left" to JsonPrimitive(true)))
    when {
      step.setting == "dnd" -> DND_FILTERS[step.to.contentOrNull]?.let { setDnd(context, it) }
      step.setting == "ringer" -> step.to.contentOrNull?.takeIf { it in RINGER }?.let { setRinger(context, it) }
      else -> step.to.intOrNull?.let { index -> runCatching { audio?.setStreamVolume(streamOf(step.setting.removePrefix("volume.")), index, 0) } }
    }
    val after: JsonElement = when {
      step.setting == "dnd" -> JsonPrimitive(dnd(context))
      step.setting == "ringer" -> JsonPrimitive(ringer(context))
      else -> JsonPrimitive(audio?.getStreamVolume(streamOf(step.setting.removePrefix("volume."))))
    }
    return done(mapOf("value" to after))
  }

  // --- the notice ------------------------------------------------------------------------------------------------------

  private fun channel(context: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    if (manager.getNotificationChannel(CHANNEL) != null) return
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL, context.getString(R.string.routine_channel), NotificationManager.IMPORTANCE_HIGH).apply { description = context.getString(R.string.routine_channel_about) },
    )
  }

  fun noticeId(stepId: String): Int = ("routine-step:$stepId").hashCode()

  private suspend fun notice(context: Context, step: PhoneStep.Notice): JsonObject {
    if (!Reminders.canNotify(context)) return failed("notifications from Medra are off on this phone", mapOf("posted" to JsonPrimitive(false)))
    channel(context)
    val builder = NotificationCompat.Builder(context, CHANNEL)
      .setSmallIcon(R.drawable.ic_stat_medra)
      .setContentTitle(step.title ?: context.getString(R.string.routine_notice_title))
      .setContentText(step.text)
      .setStyle(NotificationCompat.BigTextStyle().bigText(step.text))
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setAutoCancel(true)
    for ((i, button) in step.buttons.withIndex()) {
      val pending = if (button.opens == null) {
        val tap = Intent(context, PhoneStepReceiver::class.java).setAction("$ACTION_DONE.${step.id}").putExtra(EXTRA_STEP, step.id)
        PendingIntent.getBroadcast(context, noticeId(step.id) + i, tap, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
      } else {
        // Opening an app is the person's tap on the notice: Android lets an app open another only from such a tap.
        val launch = context.packageManager.getLaunchIntentForPackage(button.opens) ?: return failed("${button.opens} is not installed on this phone", mapOf("posted" to JsonPrimitive(false)))
        PendingIntent.getActivity(context, noticeId(step.id) + i, launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
      }
      builder.addAction(0, button.label, pending)
    }
    runCatching { NotificationManagerCompat.from(context).notify(noticeId(step.id), builder.build()) }.onFailure { return failed("Android did not post the notice: ${it.message}".take(300)) }
    val manager = context.getSystemService(NotificationManager::class.java)
    val end = System.currentTimeMillis() + settings.noticeReadMillis
    while (true) {
      if (manager?.activeNotifications?.any { it.id == noticeId(step.id) } == true) return done(mapOf("posted" to JsonPrimitive(true)))
      if (System.currentTimeMillis() >= end) return failed("the notice is not among the phone's notifications", mapOf("posted" to JsonPrimitive(false)))
      delay(100)
    }
  }

  /** The person tapped «Hecho»: the notice goes, and the run it came from hears it. */
  suspend fun tappedDone(context: Context, stepId: String): Boolean {
    NotificationManagerCompat.from(context).cancel(noticeId(stepId))
    val connection = runCatching { Connection.shared() }.getOrNull() ?: return false
    val reply = connection.request("POST", "/routines/phone-steps/$stepId/done", "{}")
    return reply != null && reply.code in 200..299
  }
}

/** «Hecho» on a routine's notice. Only Medra's own pending intent reaches it. */
class PhoneStepReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action?.startsWith(PhoneStepRunner.ACTION_DONE) != true) return
    val step = intent.getStringExtra(PhoneStepRunner.EXTRA_STEP) ?: return
    val held = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        PhoneStepRunner.tappedDone(context.applicationContext, step)
      } finally {
        held.finish()
      }
    }
  }
}
