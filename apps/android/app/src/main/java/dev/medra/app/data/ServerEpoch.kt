package dev.medra.app.data

import android.content.Context
import dev.medra.app.learning.SignalKeep
import dev.medra.app.learning.SignalKind
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * What the phone keeps for itself, by whether it goes when the server forgets everything (POST /forget-everything). What
 * the server forgot, the phone forgets: the conversations, the kept answers of the screens, the live apps' last screens and
 * the signals heard and not sent yet. Pairing, the person's settings, the home's layout and the features stay, as the
 * server keeps its devices and its setup.
 */
enum class PhoneKeep(val forgottenWithServer: Boolean) {
  Conversations(true),
  KeptReads(true),
  LiveApps(true),
  UnsentSignals(true),
  Pairing(false),
  Settings(false),
  HomeLayout(false),
  Features(false),
}

/** The one rule over [PhoneKeep]: what goes from the phone when the server reports it forgot everything. */
fun forgottenOnWipe(): Set<PhoneKeep> = PhoneKeep.entries.filter { it.forgottenWithServer }.toSet()

/**
 * The server's data epoch (`data_epoch` in `GET /devices/me`), which changes when it forgets everything. The phone keeps the
 * last one it saw for each server; when it changes, the phone forgets what the server forgot ([forgottenOnWipe]) and every
 * screen reads again.
 */
object ServerEpoch {
  private const val PREFS = "medra_server_epoch"
  private val json = Json { ignoreUnknownKeys = true }

  /** Whether going from [known] to [now] means the server forgot everything. A first sight, or a server without epochs, is not. */
  fun wiped(known: String?, now: String?): Boolean = known != null && now != null && known != now

  fun epochOf(body: String): String? =
    runCatching { json.parseToJsonElement(body).jsonObject["data_epoch"]?.jsonPrimitive?.contentOrNull }.getOrNull()?.takeIf { it.isNotBlank() }

  /** Reads the epoch and, when it changed, forgets what the server forgot. True when it did. */
  suspend fun check(context: Context, connection: Connection = Connection.shared(), clock: () -> Long = System::currentTimeMillis): Boolean {
    val server = connection.server() ?: return false
    val reply = connection.request("GET", connection.settings.probePath)?.takeIf { it.code == 200 && it.keptAt == null } ?: return false
    val now = epochOf(reply.body) ?: return false
    val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val known = prefs.getString(server.url, null)
    prefs.edit().putString(server.url, now).apply()
    if (!wiped(known, now)) return false
    forget(context, connection, clock())
    connection.readAgain()
    return true
  }

  /** Forgets on the phone everything of [forgottenOnWipe]. */
  fun forget(context: Context, connection: Connection, now: Long) {
    val app = context.applicationContext
    forgottenOnWipe().forEach { keep ->
      when (keep) {
        PhoneKeep.Conversations -> File(app.filesDir, "conversations").deleteRecursively()
        PhoneKeep.KeptReads -> connection.forgetKept(KeptKind.entries.filter { it.forgottenWithServer }.toSet())
        PhoneKeep.LiveApps -> LiveCache.forgetAll(app)
        PhoneKeep.UnsentSignals -> {
          // Nothing heard before the deletion is sent after it: a kind that was being sent starts again from now.
          val signals = SignalKeep(app)
          SignalKind.entries.forEach { kind ->
            val sent = signals.cursor(kind) != null
            val covering = signals.coveredFrom(kind) != null
            signals.clear(kind)
            if (sent) signals.moveCursor(kind, now)
            if (covering) signals.moveCovered(kind, now)
          }
        }
        PhoneKeep.Pairing, PhoneKeep.Settings, PhoneKeep.HomeLayout, PhoneKeep.Features -> Unit
      }
    }
  }
}
