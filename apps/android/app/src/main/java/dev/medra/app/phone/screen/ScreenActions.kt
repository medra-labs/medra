package dev.medra.app.phone.screen

import android.content.Context
import dev.medra.app.phone.PhoneAction
import dev.medra.app.phone.PhoneResult
import dev.medra.app.settings.ScreenDriverSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** The screen actions an agent can send the phone, as the server's tools name them (`ask`, `kind: phone`). */
enum class ScreenKind(val wire: String) {
  Read("screen_read"),
  Tap("screen_tap"),
  Type("screen_type"),
  Swipe("screen_swipe"),
  Back("screen_back");

  companion object {
    fun of(wire: String): ScreenKind? = entries.firstOrNull { it.wire == wire }
  }
}

/**
 * The person's switch on this phone for letting agents use its screen, off until they turn it on in Ajustes. The server
 * has its own (`phone_control.on`); both must be on.
 */
object ScreenControl {
  private const val PREFS = "medra-screen-control"
  private const val ON = "on"
  private val state = MutableStateFlow<Boolean?>(null)

  fun on(context: Context): Boolean =
    state.value ?: context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ON, false).also { state.value = it }

  fun flow(context: Context): StateFlow<Boolean?> { on(context); return state }

  fun set(context: Context, on: Boolean) {
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ON, on).apply()
    state.value = on
  }
}

/**
 * Does an agent's screen action: checks the gate ([screenGate]), reads or acts through the [ScreenDriver], and answers
 * the way the server reads it: `{done: true, screen, shot?}` with the screen as it is after the action, or
 * `{done: false, why, error}`. One action at a time, so two never interleave on one screen.
 */
class ScreenActions(
  private val driver: ScreenDriver,
  private val gate: suspend () -> String?,
) {
  private val lock = Mutex()

  private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
  private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

  private fun invalid(what: String) = PhoneResult(false, ScreenWhy.INVALID, error = "unreadable $what")

  suspend fun perform(kind: ScreenKind, action: PhoneAction): PhoneResult = lock.withLock {
    gate()?.let { why -> return PhoneResult(false, why, error = "the phone cannot use its screen now: $why") }
    val p = action.params
    val outcome = when (kind) {
      ScreenKind.Read -> driver.read()
      ScreenKind.Tap -> {
        val id = p.text("screen_id") ?: return invalid("screen_id")
        val index = p.int("index") ?: return invalid("index")
        driver.tap(id, index)
      }
      ScreenKind.Type -> {
        val id = p.text("screen_id") ?: return invalid("screen_id")
        val index = p.int("index") ?: return invalid("index")
        val text = p.text("text") ?: return invalid("text")
        driver.type(id, index, text)
      }
      ScreenKind.Swipe -> driver.swipe(SwipeDirection.of(p.text("direction")) ?: return invalid("direction"))
      ScreenKind.Back -> driver.back()
    }
    when (outcome) {
      is ScreenOutcome.Failed -> PhoneResult(false, outcome.why, error = outcome.error)
      is ScreenOutcome.Done -> {
        // A picture only when asked for, and a failed one does not undo what was done.
        val shot = if ((p["shot"] as? JsonPrimitive)?.booleanOrNull == true) (driver.shot() as? ShotOutcome.Done)?.jpegBase64 else null
        PhoneResult(true, screen = outcome.screen.json(), shot = shot)
      }
    }
  }

  companion object {
    @Volatile private var shared: ScreenActions? = null

    /** The phone's own: Shizuku's screen service, the person's switch and Shizuku's status as the gate. */
    fun of(context: Context, settings: ScreenDriverSettings = ScreenDriverSettings()): ScreenActions =
      shared ?: synchronized(this) {
        shared ?: ScreenActions(HostScreenDriver(ShizukuScreenHost(settings), settings)) {
          screenGate(ScreenControl.on(context), ShizukuAccess.status(context, settings), ScreenRuns.halted())
        }.also { shared = it }
      }
  }
}
