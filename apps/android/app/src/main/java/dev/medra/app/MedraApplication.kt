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
    // Whenever the server can be reached, the update check runs if it is due, and widgets that went stale read again.
    scope.launch { connection.state.filter { it == Reach.Reachable }.collect { updater.checkIfDue() } }
    scope.launch { connection.recovered.collect { WidgetRefresh.once(this@MedraApplication); updater.checkIfDue() } }
  }
}
