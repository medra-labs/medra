package dev.medra.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One preference of the person's profile (services/src/medra/profile.py): a text of their own words or one of [choices].
 * [value] is the one that counts, and [source] says where it came from: `person`, `learned` or `default`.
 */
@Serializable
data class Preference(
  val id: String,
  val kind: String = "text",
  val value: String? = null,
  val source: String = "default",
  val confidence: Double? = null,
  val changed: String? = null,
  val default: String? = null,
  val choices: List<String> = emptyList(),
  @SerialName("max_chars") val maxChars: Int? = null,
  val multiline: Boolean = false,
)

/** Something learned about the person, put to them before it applies. Nothing proposes yet. */
@Serializable
data class ProfileProposal(val id: String, val preference: String, val value: String, val confidence: Double = 0.0, val reason: String = "")

/** The profile as the server keeps it, and [prompt]: what the agents read of it, word for word. */
@Serializable
data class ProfileListing(val preferences: List<Preference> = emptyList(), val proposals: List<ProfileProposal> = emptyList(), val prompt: String = "")

/** A preference as the server stored it after a change, and what the agents read now. */
@Serializable
data class PreferenceSaved(val preference: Preference, val prompt: String = "")

/** Reads the person's profile and keeps a change to one preference. */
class ProfileClient(private val connection: Connection = Connection.shared()) {
  /** Null when the server cannot be reached. */
  suspend fun read(): ProfileListing? =
    connection.request("GET", "/profile?lang=${java.util.Locale.getDefault().toLanguageTag()}")?.takeIf { it.code == 200 }?.let { runCatching { listing(it.body) }.getOrNull() }

  /** Keeps [value] for one preference (null forgets it). What the server stored, or null when it was not kept. */
  suspend fun set(id: String, value: String?): PreferenceSaved? {
    val body = JsonObject(mapOf("value" to (value?.let { JsonPrimitive(it) } ?: JsonNull))).toString()
    val reply = connection.request("POST", "/profile/preferences/$id?lang=${java.util.Locale.getDefault().toLanguageTag()}", body)?.takeIf { it.code == 200 } ?: return null
    return runCatching { json.decodeFromString<PreferenceSaved>(reply.body) }.getOrNull()
  }

  companion object {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    fun listing(text: String): ProfileListing = json.decodeFromString(text)

    fun saved(text: String): PreferenceSaved = json.decodeFromString(text)
  }
}
