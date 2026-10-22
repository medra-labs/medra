package dev.medra.app.data

import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The morning summary as the server keeps it (`GET /morning`, services/src/medra/morning.py): whether it is made, at what
 * time, whether it also notifies, when it comes next (after the quiet hours, [moved] when they push it), and whether
 * today's is made. [enabled] is false when the server does not make one at all.
 */
@Serializable
data class MorningState(
  val on: Boolean = false,
  val at: String = "07:30",
  val notify: Boolean = true,
  val enabled: Boolean = true,
  val name: String = "",
  val next: String? = null,
  val moved: Boolean = false,
  @SerialName("made_today") val madeToday: Boolean = false,
  @SerialName("quiet_hours") val quietHours: String? = null,
)

/** A change to the morning summary: any of on, the time, the notification. */
data class MorningChange(val on: Boolean? = null, val at: String? = null, val notify: Boolean? = null)

/** Where the morning summary's choice comes from, so the screens can be tested without a server. */
interface MorningSource {
  /** The summary as the server has it; null when it cannot be reached or has none. */
  suspend fun get(): MorningState?

  /** Keeps a change and answers with the summary as read back; null when it did not reach the server. */
  suspend fun set(change: MorningChange): MorningState?
}

class MorningClient(private val connection: Connection = Connection.shared(), private val language: () -> String = { Locale.getDefault().toLanguageTag() }) : MorningSource {
  override suspend fun get(): MorningState? =
    connection.request("GET", "/morning?lang=${language()}")?.takeIf { it.code == 200 }?.let { state(it.body) }

  override suspend fun set(change: MorningChange): MorningState? =
    connection.request("POST", "/morning?lang=${language()}", body(change))?.takeIf { it.code == 200 }?.let { state(it.body) }

  companion object {
    fun state(text: String): MorningState? = runCatching { RoutinesClient.json.decodeFromString<MorningState>(text) }.getOrNull()

    fun body(change: MorningChange): String =
      JsonObject(buildMap {
        change.on?.let { put("on", JsonPrimitive(it)) }
        change.at?.let { put("at", JsonPrimitive(it)) }
        change.notify?.let { put("notify", JsonPrimitive(it)) }
      }).toString()
  }
}

/** [at] ("HH:MM") moved by [minutes], round the clock. */
fun shiftTime(at: String, minutes: Int): String {
  val parts = at.split(":")
  val total = ((parts.getOrNull(0)?.toIntOrNull() ?: 7) * 60 + (parts.getOrNull(1)?.toIntOrNull() ?: 30) + minutes).mod(24 * 60)
  return "%02d:%02d".format(total / 60, total % 60)
}
