package dev.medra.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dev.medra.app.data.AskCards
import dev.medra.app.data.CardAnswer
import dev.medra.app.phone.PhoneAction
import dev.medra.app.phone.PhoneActor
import dev.medra.app.phone.screen.ScreenControl
import dev.medra.app.phone.screen.ShizukuAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * A debug build's way to walk the screen driver from a terminal, through the same path an agent's action takes
 * ([PhoneActor]), and read the answer the server would get in logcat (tag `MedraScreen`):
 *
 * ```
 * adb shell am broadcast -n dev.medra.app/.debug.ScreenProbe --es action screen_read
 * adb shell am broadcast -n dev.medra.app/.debug.ScreenProbe --es action screen_tap --es params '{"screen_id":"s1","index":3}'
 * adb shell am broadcast -n dev.medra.app/.debug.ScreenProbe --es action status
 * adb shell am broadcast -n dev.medra.app/.debug.ScreenProbe --es action allow   # Shizuku's permission dialog
 * adb shell am broadcast -n dev.medra.app/.debug.ScreenProbe --es action on --ez value true
 * ```
 *
 * It is never in a release build.
 */
class ScreenProbe : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val app = context.applicationContext
    val action = intent.getStringExtra("action").orEmpty()
    val pending = goAsync()
    scope.launch {
      try {
        val line = when (action) {
          "status" -> "status ${ShizukuAccess.status(app).wire} on=${ScreenControl.on(app)}"
          "on" -> { ScreenControl.set(app, intent.getBooleanExtra("value", true)); "on=${ScreenControl.on(app)}" }
          "allow" -> { launch(Dispatchers.Main) { ShizukuAccess.request { Log.i(TAG, "allowed=$it") } }; "asked" }
          else -> {
            val params = intent.getStringExtra("params")?.let { Json.parseToJsonElement(it) as? JsonObject } ?: JsonObject(emptyMap())
            val started = System.currentTimeMillis()
            val result = PhoneActor.of(app).perform(PhoneAction(action, params, "probe"))
            "answer ${System.currentTimeMillis() - started}ms " + AskCards.json(CardAnswer.Phone(result)).toString()
          }
        }
        // Logcat cuts long lines: the answer goes out in pieces.
        line.chunked(3000).forEach { Log.i(TAG, it) }
      } catch (e: Throwable) {
        Log.e(TAG, "failed", e)
      } finally {
        pending.finish()
      }
    }
  }

  private companion object {
    const val TAG = "MedraScreen"
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  }
}
