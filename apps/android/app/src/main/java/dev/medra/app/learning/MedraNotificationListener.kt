package dev.medra.app.learning

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.medra.app.routines.Heard
import dev.medra.app.routines.RoutineWatch

/**
 * Notes that another app posted a notification: when, which app and its category, never its title or text. Only while
 * [mayCollect] lets the notifications signal run; the batch sends what it noted (Collectors.kt). Ongoing ones (music, a
 * download) and group summaries are not news, and Medra's own are left out.
 */
class MedraNotificationListener : NotificationListenerService() {
  override fun onNotificationPosted(sbn: StatusBarNotification?) {
    sbn ?: return
    val n = sbn.notification ?: return
    if (sbn.packageName == packageName || sbn.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
    // A routine that starts on this app's notifications hears it at once (routines/RoutineWatch.kt); its title and text are
    // read only for an app the routines watch, and go only when the server lets text go.
    val label = Readers.label(this, sbn.packageName)
    if (RoutineWatch.watchesApp(this, sbn.packageName, label ?: sbn.packageName)) {
      val extras = n.extras
      RoutineWatch.heard(this, Heard.Notice(sbn.packageName, label ?: sbn.packageName, extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString(), extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()), sbn.postTime)
    }
    val keep = SignalKeep(this)
    if (!mayCollect(SignalKind.Notifications, keep.server, Permissions.granted(this))) return
    keep.heardNotice(NoticeSeen(sbn.postTime, sbn.packageName, label, n.category), Collectors.settings.notificationsKept)
  }

  override fun onListenerConnected() {
    // Access was just given (or the phone restarted): the collectors take it in.
    Collectors.sync(this)
    RoutineWatch.refreshSoon(this)
  }
}
