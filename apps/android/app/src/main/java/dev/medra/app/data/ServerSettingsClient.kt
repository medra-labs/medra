package dev.medra.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/**
 * One setting of the person's server (services/src/medra/overrides.py): its dotted [name], what it is for, its [kind]
 * (`switch`, `number`, `decimal`, `text`, `choice`, `path`, `list`, `map`, `group`) and its [value] now. [editable] says the
 * phone may change it; when not, [reason] says why (`secret`, `security`, `network`, `path`, `complex`, `long_text`,
 * `server`). A secret comes without its value, only whether it is [set]. [base] is what the server says with nothing from
 * the phone, and [changed] that the phone's value is the one that counts.
 */
@Serializable
data class ServerSetting(
  val name: String,
  val description: String = "",
  val kind: String = "text",
  val editable: Boolean = false,
  val reason: String? = null,
  val changed: Boolean = false,
  val optional: Boolean = false,
  val value: JsonElement? = null,
  val base: JsonElement? = null,
  val set: Boolean? = null,
  val choices: List<String> = emptyList(),
  val ge: Double? = null,
  val gt: Double? = null,
  val le: Double? = null,
  val lt: Double? = null,
  /** Its name in the language the phone asked in, when the server has one (Avanzado's titles). */
  val title: String = "",
)

@Serializable
data class ServerSettingsListing(val settings: List<ServerSetting> = emptyList())

@Serializable
data class ServerSettingSaved(val setting: ServerSetting)

/** What a change answered: the setting as the server read it back, or why it was not kept. */
sealed interface SettingChange {
  data class Kept(val setting: ServerSetting) : SettingChange

  /** The server said no, with its words (a value out of range, a setting the phone may not change). */
  data class Refused(val message: String) : SettingChange

  data object Unreachable : SettingChange
}

/** Reads every setting of the person's server and changes the ones the phone may. */
class ServerSettingsClient(private val connection: Connection = Connection.shared()) {
  /** Null when the server cannot be reached. */
  suspend fun list(): ServerSettingsListing? =
    connection.request("GET", "/settings?lang=${java.util.Locale.getDefault().toLanguageTag()}", readTimeoutMillis = 20_000)?.takeIf { it.code == 200 }?.let { runCatching { listing(it.body) }.getOrNull() }

  /** Keeps [value] for [name] (JsonNull gives it back to the server's own value). */
  suspend fun change(name: String, value: JsonElement): SettingChange {
    val body = JsonObject(mapOf("value" to value)).toString()
    val reply = connection.request("POST", "/settings/$name?lang=${java.util.Locale.getDefault().toLanguageTag()}", body) ?: return SettingChange.Unreachable
    if (reply.code != 200) return SettingChange.Refused(runCatching { json.decodeFromString<Detail>(reply.body).detail }.getOrNull().orEmpty())
    return runCatching { SettingChange.Kept(json.decodeFromString<ServerSettingSaved>(reply.body).setting) }.getOrElse { SettingChange.Unreachable }
  }

  @Serializable private data class Detail(val detail: String = "")

  companion object {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    fun listing(text: String): ServerSettingsListing = json.decodeFromString(text)

    val reset: JsonElement = JsonNull
  }
}
