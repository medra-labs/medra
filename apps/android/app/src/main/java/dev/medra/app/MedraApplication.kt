package dev.medra.app

import android.app.Application
import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import dev.medra.app.data.CheckClock
import dev.medra.app.data.PhoneNetwork
import dev.medra.app.data.Reach
import dev.medra.app.data.SystemInstaller
import dev.medra.app.data.Updater
import dev.medra.app.settings.UpdateSettings
import dev.medra.app.widgets.WidgetRefresh
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/** Makes the app's one connection to the person's server and the updater, before any screen or widget asks for them. */
class MedraApplication : Application() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  override fun onCreate() {
    super.onCreate()
    // Whether a Medra screen is in front: a phone action checks that the other app's screen really came up over it.
    dev.medra.app.phone.MedraForeground.track(this)
    // The icon set is read once, here, before the first screen draws an icon.
    scope.launch { dev.medra.app.ui.render.Lucide.warm(this@MedraApplication) }
    val connection = PhoneNetwork.connect(this, scope)
    val installed = runCatching { PackageInfoCompat.getLongVersionCode(packageManager.getPackageInfo(packageName, 0)) }.getOrDefault(0L)
    val prefs = getSharedPreferences("medra-updates", Context.MODE_PRIVATE)
    val clock = object : CheckClock {
      override fun last(): Long? = prefs.getLong("checked", 0L).takeIf { it > 0 }
      override fun checked(atMillis: Long) { prefs.edit().putLong("checked", atMillis).apply() }
    }
    val notes = dev.medra.app.data.PrefsNotesKeeper(getSharedPreferences("medra-whats-new", Context.MODE_PRIVATE))
    val updater = Updater(connection, UpdateSettings(), installed, File(cacheDir, "updates"), clock, SystemInstaller(this), scope, notes = notes)
    Updater.install(updater)
    // Runs that wait for the person while they are elsewhere become notifications (docs/ANDROID.md, "Questions while away").
    dev.medra.app.questions.QuestionWatch.start(this)
    // What agents send is fetched by the same background passes, which keep coming while it is on (docs/ANDROID.md,
    // "Notifications from agents").
    val notices = dev.medra.app.notifications.AgentNotices.start(this)
    if (notices.settings.show) {
      dev.medra.app.questions.QuestionWatch.keepPassing(this, notices.settings.backgroundMinutes * 60L, dev.medra.app.questions.QuestionWatch.settings)
    }
    // The signals the person allowed: the batch and the screen's receiver run only while the server's switch and Android's
    // permission are both on, as last known (learning/Collectors.kt). A permission taken away meanwhile stops its collector here.
    dev.medra.app.features.Features.start(this)
    dev.medra.app.learning.Collectors.sync(this)
    // What the routines ask the phone to watch: registered from what was last read, and read again (routines/RoutineWatch.kt).
    dev.medra.app.routines.RoutineWatch.start(this)
    // The routines the phone runs by itself: the next slot's alarm from the plan kept, and the plan read again
    // (routines/PhonePlanRunner.kt).
    dev.medra.app.routines.PhonePlanRunner.start(this)
    // The parts' stylesheet: the copy the server last gave, or the one built in, and asked again whenever the server is reached.
    val stylesheet = dev.medra.app.data.Stylesheet(File(filesDir, "sandbox")) { assets.open("sandbox/medra.css").bufferedReader().use { it.readText() } }
    dev.medra.app.data.Stylesheet.install(stylesheet)
    // Whenever the server can be reached, the update check runs if it is due, and widgets that went stale read again. What
    // the phone keeps of a server that forgot everything goes (ServerEpoch), and the features and the signals' switches are
    // read again, so a collector switched on or off elsewhere follows at once.
    scope.launch { connection.state.filter { it == Reach.Reachable }.collect { updater.checkIfDue(); stylesheet.refresh(connection); dev.medra.app.data.ServerEpoch.check(this@MedraApplication, connection); dev.medra.app.learning.Collectors.refresh(this@MedraApplication); dev.medra.app.alarm.AlarmFallback.refresh(this@MedraApplication); dev.medra.app.alarm.AlarmRings.refresh(this@MedraApplication); dev.medra.app.routines.RoutineWatch.refresh(this@MedraApplication); dev.medra.app.routines.PhoneStepRunner.check(this@MedraApplication); dev.medra.app.routines.PhonePlanRunner.refresh(this@MedraApplication) } }
    scope.launch { connection.recovered.collect { WidgetRefresh.once(this@MedraApplication); updater.checkIfDue() } }
  }
}
