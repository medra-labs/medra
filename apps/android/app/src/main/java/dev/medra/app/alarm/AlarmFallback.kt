package dev.medra.app.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import dev.medra.app.data.Connection
import dev.medra.app.settings.AlarmFallbackSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json

/**
 * The phone as a dead man's switch (docs/PLATFORM.md): the server says when it means to wake the person tonight, the phone
 * sets its own alarm a grace after it, and when that fires it asks the server for a few seconds. It stays silent only when
 * the server says the house woke the person (verified), or nobody rings tonight (disarmed, off); otherwise it rings
 * (AlarmRing). The rules are in AlarmRules.kt, tested without a phone; this is the phone's side of them.
 */
object AlarmFallback {
  private const val PREFS = "medra_alarm_fallback"
  private const val KEY_ON = "on"
  private const val KEY_KEPT = "kept"
  const val ACTION_FIRE = "dev.medra.app.alarm.FIRE"
  const val ACTION_SNOOZED = "dev.medra.app.alarm.SNOOZED"
  const val EXTRA_NIGHT = "night"
  const val ACTION_ROUTINE_RING = "dev.medra.app.alarm.ROUTINE_RING"
  const val EXTRA_LABEL = "label"
  // A routine's ring (routines/PhoneStepRunner.kt) is named so; it is never the Despertador's night.
  const val ROUTINE = "routine:"
  private const val CODE_FIRE = 7101
  private const val CODE_SNOOZE = 7102
  private const val CODE_SHOW = 7103
  private const val CODE_ROUTINE = 7104

  fun isRoutine(night: String): Boolean = night.startsWith(ROUTINE)

  /** A ring that is not the fallback's night (a routine's, or one of the Despertador's alarms): its snooze rings again with its own words. */
  fun isOwnRing(night: String): Boolean = isRoutine(night) || night.startsWith(AlarmRings.PREFIX)

  val settings = AlarmFallbackSettings()
  private val json = Json { ignoreUnknownKeys = true }
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  /** The person's switch. On unless they turned it off; the server's alarm clock being off is what keeps it quiet otherwise. */
  fun isOn(context: Context): Boolean = prefs(context).getBoolean(KEY_ON, true)

  fun setOn(context: Context, on: Boolean) {
    prefs(context).edit().putBoolean(KEY_ON, on).apply()
    if (on) refreshSoon(context) else cancel(context)
  }

  fun kept(context: Context): KeptAlarm? =
    prefs(context).getString(KEY_KEPT, null)?.let { runCatching { json.decodeFromString(KeptAlarm.serializer(), it) }.getOrNull() }

  private fun keep(context: Context, kept: KeptAlarm?) {
    prefs(context).edit().apply { if (kept == null) remove(KEY_KEPT) else putString(KEY_KEPT, json.encodeToString(KeptAlarm.serializer(), kept)) }.apply()
  }

  // --- reading tonight -------------------------------------------------------------------------------------------------

  /** Asks the server for tonight's alarm, within [timeoutSeconds]. An answer kept from before is no answer. */
  suspend fun ask(timeoutSeconds: Int = settings.pollTimeoutSeconds): ServerAnswer {
    val millis = timeoutSeconds.coerceIn(1, 8) * 1000
    val connection = runCatching { Connection.shared() }.getOrNull() ?: return ServerAnswer.NoNetwork
    var reached = false
    val answer = withTimeoutOrNull(millis.toLong()) {
      val reply = connection.request("GET", "/alarm-clock/tonight", null, millis, millis)
      reached = true
      when {
        reply == null || reply.keptAt != null -> ServerAnswer.NoNetwork
        reply.code !in 200..299 -> ServerAnswer.Error
        else -> Tonight.parse(reply.body)?.let { ServerAnswer.Got(it) } ?: ServerAnswer.Error
      }
    }
    return answer ?: if (reached) ServerAnswer.Error else ServerAnswer.Timeout
  }

  /** Reads tonight's alarm and sets or cancels the phone's: after the server works the evening out, on a push, on reconnecting. */
  fun refreshSoon(context: Context) {
    val app = context.applicationContext
    scope.launch { refresh(app) }
  }

  suspend fun refresh(context: Context) {
    val answer = ask(timeoutSeconds = 8)
    if (answer is ServerAnswer.Got) apply(context, answer.tonight)
  }

  /** Follows what the server said: sets the alarm for an armed night ahead, cancels it for anything else. */
  fun apply(context: Context, tonight: Tonight, nowMillis: Long = System.currentTimeMillis()) {
    when (val p = plan(tonight, isOn(context), nowMillis)) {
      is Plan.Set -> {
        val before = kept(context)
        keep(context, KeptAlarm(p.night, p.atMillis, before?.snoozeAtMillis?.takeIf { before.night == p.night }))
        set(context, p.atMillis, CODE_FIRE, ACTION_FIRE, p.night)
      }
      Plan.Cancel -> cancel(context)
    }
  }

  /** Cancels the night's alarm and any snooze. A ring already sounding goes on until the person stops it. */
  fun cancel(context: Context) {
    keep(context, null)
    alarms(context)?.let { am ->
      am.cancel(pending(context, CODE_FIRE, ACTION_FIRE, null))
      am.cancel(pending(context, CODE_SNOOZE, ACTION_SNOOZED, null))
    }
  }

  /** Sets every alarm still ahead again from what is kept (after a restart, a clock or zone change, an update). */
  fun rearmAll(context: Context, nowMillis: Long = System.currentTimeMillis()) {
    val again = rearm(kept(context), isOn(context), nowMillis)
    again.fire?.let { set(context, it.atMillis, CODE_FIRE, ACTION_FIRE, it.night) }
    again.snooze?.let { set(context, it.atMillis, CODE_SNOOZE, ACTION_SNOOZED, it.night) }
  }

  /** The snooze rang: it is not set again after a restart. */
  fun snoozeRang(context: Context) {
    kept(context)?.let { keep(context, it.copy(snoozeAtMillis = null)) }
  }

  /** Puts the ring off [AlarmFallbackSettings.snoozeMinutes]; the snooze rings without asking, since the person asked for it. */
  fun snooze(context: Context, night: String, nowMillis: Long = System.currentTimeMillis()) {
    val at = nowMillis + settings.snoozeMinutes.coerceAtLeast(1) * 60_000L
    if (isOwnRing(night)) {
      // A routine's ring, or an alarm's, rings again later, and never touches the fallback's night.
      set(context, at, CODE_ROUTINE, ACTION_ROUTINE_RING, night, AlarmRing.labelOf(night))
      return
    }
    val before = kept(context)
    keep(context, KeptAlarm(night, before?.atMillis ?: at, at))
    set(context, at, CODE_SNOOZE, ACTION_SNOOZED, night)
  }

  // --- the system's alarm ----------------------------------------------------------------------------------------------

  private fun alarms(context: Context) = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

  /** Whether exact alarms are allowed (Android 12 on asks the person; 14 on it starts denied). Without it the alarm is inexact. */
  fun canExact(context: Context): Boolean = Build.VERSION.SDK_INT < 31 || alarms(context)?.canScheduleExactAlarms() == true

  /** Whether the ring may cover the screen when the phone is locked (Android 14 on, a special access). */
  fun canFullScreen(context: Context): Boolean = NotificationManagerCompat.from(context).canUseFullScreenIntent()

  /** The system's screen to allow exact alarms, or null where there is nothing to allow. */
  fun exactSettings(context: Context): Intent? =
    if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")) else null

  /** The system's screen to allow full screen notifications, or null where there is nothing to allow. */
  fun fullScreenSettings(context: Context): Intent? =
    if (Build.VERSION.SDK_INT >= 34) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}")) else null

  private fun pending(context: Context, code: Int, action: String, night: String?, label: String? = null): PendingIntent =
    PendingIntent.getBroadcast(
      context,
      code,
      Intent(context, AlarmFallbackReceiver::class.java).setAction(action).apply {
        night?.let { putExtra(EXTRA_NIGHT, it) }
        label?.let { putExtra(EXTRA_LABEL, it) }
      },
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

  /**
   * A routine's step rings now (routines/PhoneStepRunner.kt): through an exact alarm a second from now, the one way
   * Android lets a ring start from the background. False when exact alarms are not allowed.
   */
  fun ringNow(context: Context, night: String, label: String?, nowMillis: Long = System.currentTimeMillis()): Boolean {
    if (!canExact(context)) return false
    set(context, nowMillis + 1000, CODE_ROUTINE, ACTION_ROUTINE_RING, night, label)
    return true
  }

  private fun set(context: Context, atMillis: Long, code: Int, action: String, night: String, label: String? = null) =
    setAt(context, atMillis, code, action, night, label)

  /**
   * The one way Medra sets an alarm that rings (the fallback's night, a routine's ring, each of the Despertador's alarms in
   * AlarmRings): an alarm clock when exact alarms are allowed, else an inexact one that may come late. [receiver] hears it.
   */
  fun setAt(context: Context, atMillis: Long, code: Int, action: String, night: String, label: String? = null, receiver: Class<out BroadcastReceiver> = AlarmFallbackReceiver::class.java) {
    val am = alarms(context) ?: return
    val fire = if (receiver == AlarmFallbackReceiver::class.java) pending(context, code, action, night, label) else ringPending(context, code, action, night, receiver)
    runCatching {
      if (canExact(context)) {
        // An alarm clock: exact, through Doze, and the system shows it as the next alarm.
        val show = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
          PendingIntent.getActivity(context, CODE_SHOW, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        am.setAlarmClock(AlarmManager.AlarmClockInfo(atMillis, show), fire)
      } else {
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, fire)
      }
    }.onFailure { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, fire) }
  }

  /** Cancels an alarm [setAt] set with [code] and [action] for [receiver]. */
  fun cancelAt(context: Context, code: Int, action: String, receiver: Class<out BroadcastReceiver>) {
    alarms(context)?.cancel(ringPending(context, code, action, null, receiver))
  }

  /** The night's alarm fired: asks the server and rings unless it says not to. Called with the broadcast held open. */
  suspend fun fired(context: Context, night: String) {
    val answer = ask()
    if (onFire(night, answer) == Fire.Ring) AlarmRing.start(context, night)
    if (answer is ServerAnswer.Got) {
      val kept = kept(context)
      if (kept?.night == night && kept.snoozeAtMillis == null) keep(context, null)
    }
  }
}

/** The night's alarm, or its snooze. Only Medra's own alarms reach it. */
class AlarmFallbackReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val night = intent.getStringExtra(AlarmFallback.EXTRA_NIGHT) ?: return
    when (intent.action) {
      AlarmFallback.ACTION_ROUTINE_RING -> AlarmRing.start(context, night, intent.getStringExtra(AlarmFallback.EXTRA_LABEL))
      AlarmFallback.ACTION_SNOOZED -> {
        AlarmFallback.snoozeRang(context)
        AlarmRing.start(context, night)
      }
      AlarmFallback.ACTION_FIRE -> {
        val held = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
          try {
            AlarmFallback.fired(context.applicationContext, night)
          } finally {
            held.finish()
          }
        }
      }
    }
  }
}

/** After a restart, a clock or zone change, an update, or exact alarms being allowed, the alarm is set again. */
class AlarmFallbackRearmReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action in REARM_ACTIONS) {
      AlarmFallback.rearmAll(context)
      AlarmRings.rearmAll(context)
    }
  }
}
