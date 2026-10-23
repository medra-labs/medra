package dev.medra.app.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.medra.app.R
import dev.medra.app.data.Reminder
import dev.medra.app.widgets.WidgetLinks
import dev.medra.app.widgets.validAppId
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A reminder as the phone keeps it between alarms: no network is needed to ring. */
@Serializable
data class KeptReminder(val app: String, val times: List<String>, val days: List<Int>, val title: String, val text: String)

/** The first moment after [now] that is one of [times] (HH:MM) on one of [days] (1 is Monday), within a week; null when there is none. */
fun nextAt(now: ZonedDateTime, times: List<String>, days: List<Int>): ZonedDateTime? {
  val clock = times.mapNotNull { runCatching { LocalTime.parse(it.padStart(5, '0')) }.getOrNull() }.sorted()
  if (clock.isEmpty()) return null
  val due = days.filter { it in 1..7 }.ifEmpty { (1..7).toList() }.toSet()
  for (offset in 0..7) {
    val day = now.toLocalDate().plusDays(offset.toLong())
    if (day.dayOfWeek.value !in due) continue
    for (t in clock) {
      val at = day.atTime(t).atZone(now.zone)
      if (at.isAfter(now)) return at
    }
  }
  return null
}

/**
 * The apps' reminders on the phone: kept per app, each with one alarm for its next time, which posts a notification and
 * sets the next. Inexact alarms (setAndAllowWhileIdle), so no exact-alarm permission is needed and the battery is
 * spared: a reminder may come a few minutes late. Tapping the notification opens the app's page.
 */
object Reminders {
  const val CHANNEL = "reminders"
  private const val PREFS = "medra_reminders"
  private const val EXTRA_APP = "app"
  private val json = Json { ignoreUnknownKeys = true }

  private fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  fun kept(context: Context): List<KeptReminder> =
    prefs(context).all.values.mapNotNull { v -> (v as? String)?.let { runCatching { json.decodeFromString(KeptReminder.serializer(), it) }.getOrNull() } }

  /** Follows what the backend says of an app's reminder: on schedules its next time, off (or none) cancels it. */
  fun sync(context: Context, app: String, reminder: Reminder?) {
    if (reminder == null || !reminder.on || reminder.times.isEmpty()) {
      cancel(context, app)
      return
    }
    val kept = KeptReminder(app, reminder.times, reminder.days, reminder.title, reminder.text)
    prefs(context).edit().putString(app, json.encodeToString(KeptReminder.serializer(), kept)).apply()
    schedule(context, kept)
  }

  fun cancel(context: Context, app: String) {
    prefs(context).edit().remove(app).apply()
    alarms(context)?.cancel(pending(context, app))
  }

  /** After a restart every alarm is gone: they are set again from what is kept. */
  fun rescheduleAll(context: Context) = kept(context).forEach { schedule(context, it) }

  private fun alarms(context: Context) = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

  private fun pending(context: Context, app: String): PendingIntent =
    PendingIntent.getBroadcast(
      context,
      app.hashCode(),
      Intent(context, ReminderReceiver::class.java).putExtra(EXTRA_APP, app).setAction("dev.medra.app.REMIND.$app"),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

  fun schedule(context: Context, kept: KeptReminder, now: ZonedDateTime = ZonedDateTime.now()) {
    val at = nextAt(now, kept.times, kept.days) ?: return
    alarms(context)?.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), pending(context, kept.app))
  }

  fun channel(context: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.reminders_channel), NotificationManager.IMPORTANCE_DEFAULT))
  }

  /**
   * Whether a notification from Medra reaches the person: Android gave the permission (13 and later) and the person has
   * not turned Medra's notifications off in the system's settings. Every notification the phone posts asks this.
   */
  fun canNotify(context: Context): Boolean =
    (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
      androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()

  /** Rings one app's reminder now and sets its next one. */
  fun ring(context: Context, app: String) {
    if (!validAppId(app)) return
    val kept = kept(context).firstOrNull { it.app == app } ?: return
    channel(context)
    if (canNotify(context)) {
      val open = PendingIntent.getActivity(context, app.hashCode(), WidgetLinks.app(context, app), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
      val note = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_medra)
        .setContentTitle(kept.title)
        .setContentText(kept.text)
        .setContentIntent(open)
        .setAutoCancel(true)
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .addAction(dev.medra.app.notifications.Silence.action(context, "app:$app", null, app.hashCode(), CHANNEL, kept.title))
        .build()
      runCatching { NotificationManagerCompat.from(context).notify(app.hashCode(), note) }
    }
    schedule(context, kept, ZonedDateTime.now().plusSeconds(30))
  }

  fun appOf(intent: Intent?): String? = intent?.getStringExtra(EXTRA_APP)
}

/** An app's reminder is due. */
class ReminderReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    Reminders.appOf(intent)?.let { Reminders.ring(context, it) }
  }
}

/** The phone started again: the alarms are set again from what is kept. */
class RemindersBootReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) Reminders.rescheduleAll(context)
  }
}
