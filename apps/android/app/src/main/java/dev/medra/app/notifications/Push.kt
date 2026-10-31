package dev.medra.app.notifications

import android.app.Activity
import dev.medra.app.data.NotificationsClient
import dev.medra.app.settings.NoticeSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

/**
 * The optional push (docs/SELF-HOSTING.md, "Instant notifications"): when the person's server names a push server and a
 * UnifiedPush distributor such as ntfy is installed, the phone registers with it and gives the server its address. A push
 * carries no words, only "check now", and the phone then fetches as it does on its own. With nothing set up, nothing here
 * runs and the fetching alone works.
 */
object Push {
  /** Registers, or lets go, as the server says. Called when Medra comes to the front, so it needs an activity. */
  suspend fun follow(activity: Activity, settings: NoticeSettings = NoticeSettings()) {
    val state = runCatching { NotificationsClient().pushState() }.getOrNull() ?: return
    withContext(Dispatchers.Main) {
      if (!state.enabled || !settings.usePush) {
        if (UnifiedPush.getAckDistributor(activity) != null) runCatching { UnifiedPush.unregister(activity) }
        return@withContext
      }
      // No distributor installed: fetching alone it is, and nothing asks the person to choose one.
      if (UnifiedPush.getDistributors(activity).isEmpty()) return@withContext
      runCatching {
        UnifiedPush.tryUseCurrentOrDefaultDistributor(activity) { ok -> if (ok) runCatching { UnifiedPush.register(activity, messageForDistributor = "Medra") } }
      }
    }
  }
}

/** Where the distributor reaches Medra: a new address goes to the server, and a message means "fetch now". */
class MedraPushService : PushService() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
    scope.launch { runCatching { NotificationsClient().register(endpoint.url) } }
  }

  override fun onMessage(message: PushMessage, instance: String) {
    AgentNotices.checkSoon(applicationContext)
    // The push carries no words: tonight's alarm may have changed (a new evening, a check marking it), so it is read again.
    dev.medra.app.alarm.AlarmFallback.refreshSoon(applicationContext)
    dev.medra.app.alarm.AlarmRings.refreshSoon(applicationContext)
    // The server pushes when what the routines ask the phone to watch changed.
    dev.medra.app.routines.RoutineWatch.refreshSoon(applicationContext)
    // A routine's step may wait for the phone (routines/PhoneStepRunner.kt).
    dev.medra.app.routines.PhoneStepRunner.checkSoon(applicationContext)
    // The routines the phone runs by itself may have changed (routines/PhonePlanRunner.kt).
    dev.medra.app.routines.PhonePlanRunner.refreshSoon(applicationContext)
  }

  override fun onRegistrationFailed(reason: FailedReason, instance: String) {}

  override fun onUnregistered(instance: String) {
    scope.launch { runCatching { NotificationsClient().forget() } }
  }
}
