package dev.medra.app.phone.screen

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import androidx.annotation.StringRes
import dev.medra.app.BuildConfig
import dev.medra.app.R
import dev.medra.app.settings.ScreenDriverSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/** What the person does to fix a [ShizukuStatus]: get the app, open it to start it, allow Medra in it, or nothing. */
enum class ShizukuFix { Install, Start, Allow, None }

/**
 * Where Shizuku is on this phone, as the agent hears it ([wire], the `why` of a refused screen action) and as Ajustes says
 * it: the step that fixes it ([step]) and what the row's button does ([fix]).
 */
enum class ShizukuStatus(val wire: String, @StringRes val title: Int, @StringRes val step: Int, val fix: ShizukuFix) {
  NotInstalled("not_installed", R.string.shizuku_not_installed, R.string.shizuku_not_installed_step, ShizukuFix.Install),
  NotRunning("not_running", R.string.shizuku_not_running, R.string.shizuku_not_running_step, ShizukuFix.Start),
  NoPermission("no_permission", R.string.shizuku_no_permission, R.string.shizuku_no_permission_step, ShizukuFix.Allow),
  Ready("ready", R.string.shizuku_ready, R.string.shizuku_ready_step, ShizukuFix.None);

  companion object {
    /**
     * The one rule for where Shizuku is, from what the phone sees: a live binder means it runs (Sui runs without the app),
     * and only a running Shizuku can say whether Medra is allowed.
     */
    fun of(installed: Boolean, running: Boolean, granted: Boolean): ShizukuStatus = when {
      running && granted -> Ready
      running -> NoPermission
      installed -> NotRunning
      else -> NotInstalled
    }
  }
}

/**
 * Whether an agent may use the screen now: the person's switch on this phone ([on]), not stopped from the notification
 * ([halted], phone/screen/ScreenRun.kt), and Shizuku ready. Null when it may; otherwise the `why` the agent is told. Every
 * screen action goes through this one check.
 */
fun screenGate(on: Boolean, status: ShizukuStatus, halted: Boolean = false): String? = when {
  !on -> SCREEN_OFF
  halted -> SCREEN_STOPPED
  status != ShizukuStatus.Ready -> status.wire
  else -> null
}

/** The `why` of a screen action while the person has not let agents use the screen on this phone. */
const val SCREEN_OFF = "phone_control_off"

/** The `why` of a screen action after the person pressed Parar: nothing more is done in that run. */
const val SCREEN_STOPPED = "stopped"

/** Shizuku on this phone: where it is, asking for its permission, and the screen service it runs for Medra. */
object ShizukuAccess {
  private const val REQUEST = 4242

  fun installed(context: Context, settings: ScreenDriverSettings = ScreenDriverSettings()): Boolean =
    runCatching { context.packageManager.getPackageInfo(settings.shizukuPackage, 0); true }.getOrDefault(false)

  fun status(context: Context, settings: ScreenDriverSettings = ScreenDriverSettings()): ShizukuStatus {
    val running = runCatching { Shizuku.pingBinder() && !Shizuku.isPreV11() }.getOrDefault(false)
    val granted = running && runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
    return ShizukuStatus.of(installed(context, settings), running, granted)
  }

  /** Asks Shizuku to let Medra in; [onResult] hears whether it did. Shizuku shows its own dialog. */
  fun request(onResult: (Boolean) -> Unit) {
    if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) return onResult(false)
    val listener = object : Shizuku.OnRequestPermissionResultListener {
      override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
        if (requestCode != REQUEST) return
        Shizuku.removeRequestPermissionResultListener(this)
        onResult(grantResult == PackageManager.PERMISSION_GRANTED)
      }
    }
    Shizuku.addRequestPermissionResultListener(listener)
    Shizuku.requestPermission(REQUEST)
  }
}

/** The screen service through Shizuku: bound once and kept, bound again after Shizuku or the service went away. */
class ShizukuScreenHost(private val settings: ScreenDriverSettings = ScreenDriverSettings()) : ScreenHost {
  private val lock = Mutex()
  @Volatile private var service: IScreenHost? = null

  private val args = Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, ScreenHostService::class.java.name))
    .daemon(false)
    .processNameSuffix("screen")
    .debuggable(BuildConfig.DEBUG)
    .version(BuildConfig.VERSION_CODE)

  private val connection = object : ServiceConnection {
    var waiting: CompletableDeferred<IScreenHost?>? = null

    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
      val s = binder?.takeIf { it.pingBinder() }?.let { IScreenHost.Stub.asInterface(it) }
      service = s
      waiting?.complete(s)
    }

    override fun onServiceDisconnected(name: ComponentName?) { service = null }
  }

  private suspend fun bound(): IScreenHost = lock.withLock {
    service?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
    val waiting = CompletableDeferred<IScreenHost?>()
    connection.waiting = waiting
    withContext(Dispatchers.Main) { Shizuku.bindUserService(args, connection) }
    withTimeoutOrNull(settings.bindTimeoutMillis) { waiting.await() } ?: error("Shizuku did not start the screen service")
  }

  private suspend fun <T> call(block: (IScreenHost) -> android.os.Bundle, value: (android.os.Bundle) -> T): Result<T> = runCatching {
    val answer = withContext(Dispatchers.IO) { block(bound()) }
    answer.getString("error")?.let { error(it) }
    value(answer)
  }

  override suspend fun dump(): Result<String> =
    call({ it.dump(settings.idleMillis, settings.idleTimeoutMillis) }) { it.getString("xml") ?: error("no dump") }

  override suspend fun input(args: List<String>): Result<Unit> = call({ it.input(args.toTypedArray(), settings.actTimeoutMillis) }) { }

  override suspend fun setText(x: Int, y: Int, text: String): Result<Unit> = call({ it.setText(x, y, text) }) { }

  /** The system's last picture of each of [packages]' recent task, by package (Open apps' cards). */
  suspend fun taskShots(packages: List<String>, maxSide: Int, quality: Int): Result<Map<String, ByteArray>> =
    call({ it.taskShots(packages.toTypedArray(), maxSide, quality) }) { b -> b.keySet().mapNotNull { k -> b.getByteArray(k)?.let { k to it } }.toMap() }

  /** Removes [packages]' recent tasks from the system's recents (a card swiped away in Open apps); how many went. */
  suspend fun removeTasks(packages: List<String>): Result<Int> =
    call({ it.removeTasks(packages.toTypedArray()) }) { it.getInt("removed") }

  override suspend fun shot(maxSide: Int, quality: Int): Result<ByteArray> =
    call({ it.shot(maxSide, quality) }) { it.getByteArray("jpeg") ?: error("no picture") }
}
