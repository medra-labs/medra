package dev.medra.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What a model costs per million tokens, as the server's settings say. Shown, never computed with. */
@Serializable
data class ModelCost(val input: Double, val output: Double, val currency: String = "USD")

/** A model configured on the server, by its name in `models` (never a key). */
@Serializable
data class ServerModel(
  val name: String,
  val label: String = name,
  val provider: String = "",
  val model: String = "",
  val vision: Boolean = false,
  val cost: ModelCost? = null,
)

/**
 * A job a model does (services/src/medra/roles.py): an agent (`agent:<id>`, with its [name]), or `routines`, `day_card`,
 * `app_live`, `app_planner`, `app_builder`, `titler`. [model] is what it uses now, [default] what it uses with no
 * choice, and [chosen] the person's choice. The routines have no single model: each runs on its agent's ([model] null).
 */
@Serializable
data class ModelRole(
  val id: String,
  val kind: String,
  val agent: String? = null,
  val name: String? = null,
  val model: String? = null,
  val default: String? = null,
  val chosen: String? = null,
  val fallbacks: List<String> = emptyList(),
)

@Serializable
data class ModelsListing(val models: List<ServerModel> = emptyList(), val roles: List<ModelRole> = emptyList())

/** Reads the models and roles, and keeps the person's choice of model for a role. */
class ModelsClient(private val connection: Connection = Connection.shared()) {
  /** Null when the server cannot be reached. */
  suspend fun list(): ModelsListing? =
    connection.request("GET", "/models")?.takeIf { it.code == 200 }?.let { runCatching { listing(it.body) }.getOrNull() }

  /** Chooses [model] for [role] (null goes back to its default). The role as the server now reads it, or null when it failed. */
  suspend fun choose(role: String, model: String?): ModelRole? {
    val body = JsonObject(mapOf("model" to (model?.let { JsonPrimitive(it) } ?: JsonNull))).toString()
    val reply = connection.request("POST", "/models/roles/$role", body)?.takeIf { it.code == 200 } ?: return null
    return runCatching { json.decodeFromString<ModelRole>(reply.body) }.getOrNull()
  }

  companion object {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    fun listing(text: String): ModelsListing = json.decodeFromString(text)
  }
}
