package dev.medra.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * A device of the person's home as a step names it ([id], `light.bedroom`) and as they know it ([name], "Luz del dormitorio"),
 * with what it measures when Home Assistant says ([deviceClass], such as `humidity`), so a slot can offer only the right ones.
 */
data class HomeEntity(val id: String, val name: String, val deviceClass: String? = null) {
  /** Its kind of device, the part of its id before the dot (`light`). */
  val domain: String get() = id.substringBefore('.')
}

/**
 * Where the plan card finds the devices a step can name, to pick one by its name (docs/PLATFORM.md, "Connections"). Null
 * when there is no list to give (no Home Assistant connected, or a server without it): the card then lets it be typed.
 */
fun interface EntitySource {
  suspend fun entities(): List<HomeEntity>?
}

/** The server's list of Home Assistant entities by friendly name. */
class HomeEntitiesClient(private val connection: Connection = Connection.shared(), private val path: String = PATH) : EntitySource {
  override suspend fun entities(): List<HomeEntity>? =
    connection.request("GET", path)?.takeIf { it.code == 200 }?.body?.let { runCatching { parse(it) }.getOrNull() }

  companion object {
    const val PATH = "/home-assistant/entities"

    /**
     * The entities in [text]: a list, or an object with `entities`, of `{id|entity_id, name|friendly_name}`. One with no id
     * is left out; one with no name is named by its id.
     */
    fun parse(text: String): List<HomeEntity> {
      val root: JsonElement = Json.parseToJsonElement(text)
      val rows = (root as? JsonArray) ?: ((root as? JsonObject)?.get("entities") as? JsonArray) ?: return emptyList()
      return rows.mapNotNull { row ->
        val o = row as? JsonObject ?: return@mapNotNull null
        fun field(vararg keys: String) = keys.firstNotNullOfOrNull { k -> runCatching { o[k]?.jsonPrimitive?.contentOrNull }.getOrNull()?.takeIf { it.isNotBlank() } }
        val id = field("id", "entity_id") ?: return@mapNotNull null
        HomeEntity(id, field("name", "friendly_name") ?: id, field("device_class"))
      }
    }
  }
}
