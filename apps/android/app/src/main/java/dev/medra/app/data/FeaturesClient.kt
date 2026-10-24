package dev.medra.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Where an optional feature sends something outside the server while it is on (services/src/medra/features.py,
 * `destinations`): a model by its [role], a places [provider], API embeddings, or a connector by its [name], each with the
 * [host] it goes to. A null host is a model the role picks itself (an agent's own).
 */
@Serializable
data class FeatureSend(val to: String, val role: String? = null, val provider: String? = null, val name: String? = null, val host: String? = null)

/** The person's own switch for a feature, besides the settings: a signal kind, a learner, or the morning summary. */
@Serializable
data class FeaturePerson(val kind: String, val name: String)

/**
 * One optional feature as `GET /features` gives it: whether it is [on] now (its own settings and everything it [depends]
 * on), the settings that turn it on, in the phone's language, the person's own switch, and what it [sends] outside.
 */
@Serializable
data class FeatureRow(
  val id: String,
  val on: Boolean = false,
  val settings: List<ServerSetting> = emptyList(),
  val person: FeaturePerson? = null,
  val depends: List<String> = emptyList(),
  val sends: List<FeatureSend> = emptyList(),
)

@Serializable
data class FeaturesListing(val features: List<FeatureRow> = emptyList())

/** Reads every optional feature of the person's server. */
class FeaturesClient(private val connection: Connection = Connection.shared()) {
  /** Null when the server cannot be reached, or is older than `GET /features`. */
  suspend fun list(): List<FeatureRow>? =
    connection.request("GET", "/features?lang=${java.util.Locale.getDefault().toLanguageTag()}", readTimeoutMillis = 20_000)
      ?.takeIf { it.code == 200 }
      ?.let { runCatching { listing(it.body).features }.getOrNull() }

  companion object {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    fun listing(text: String): FeaturesListing = json.decodeFromString(text)
  }
}
