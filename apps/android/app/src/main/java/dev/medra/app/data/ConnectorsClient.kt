package dev.medra.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A tool a connector brings, with what it does: `read`, or `write`, which asks first. */
@Serializable
data class ConnectorTool(val name: String, val title: String, val effect: String = "write")

/** A secret the connector needs, by the name of its variable on the server, and whether the server has it. Never its value. */
@Serializable
data class ConnectorSecret(val name: String, val set: Boolean)

/**
 * An outside service that brings tools over MCP, as the server lists it (services/README.md, "Connectors"). [state] is
 * `off`, `connecting`, `connected` or `failed`, with [error] saying why it failed; [kind] picks the short guide to set it up.
 */
@Serializable
data class Connector(
  val name: String,
  val title: String,
  val kind: String = "other",
  val transport: String = "stdio",
  val enabled: Boolean = true,
  val state: String = "off",
  val error: String? = null,
  val since: String? = null,
  val agents: List<String> = emptyList(),
  val tools: List<ConnectorTool> = emptyList(),
  val secrets: List<ConnectorSecret> = emptyList(),
) {
  val connected: Boolean get() = state == "connected"
  val failed: Boolean get() = state == "failed"
  val connecting: Boolean get() = state == "connecting"
  /** The secrets the server still needs before the connector can start. */
  val missing: List<String> get() = secrets.filter { !it.set }.map { it.name }
}

/** Reads the person's connectors and changes whether each is on and which agents may use it. Secrets never travel here. */
class ConnectorsClient(private val connection: Connection = Connection.shared()) {
  /** Every connector; null when the server cannot be reached. */
  suspend fun list(): List<Connector>? =
    connection.request("GET", "/connectors")?.takeIf { it.code == 200 }?.let { runCatching { connectors(it.body) }.getOrNull() }

  /** Changes [name] and answers with the connector as the server holds it now; null when it did not take the change. */
  suspend fun change(name: String, enabled: Boolean? = null, agents: List<String>? = null): Connector? =
    connection.request("POST", "/connectors/$name", changeBody(enabled, agents))?.takeIf { it.code == 200 }?.let { runCatching { json.decodeFromString<Connector>(it.body) }.getOrNull() }

  /** Starts it again now. */
  suspend fun reconnect(name: String): Connector? =
    connection.request("POST", "/connectors/$name/reconnect", "{}")?.takeIf { it.code == 200 }?.let { runCatching { json.decodeFromString<Connector>(it.body) }.getOrNull() }

  companion object {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    fun connectors(text: String): List<Connector> = json.decodeFromString(text)

    fun changeBody(enabled: Boolean?, agents: List<String>?): String =
      JsonObject(
        buildMap {
          enabled?.let { put("enabled", JsonPrimitive(it)) }
          agents?.let { put("agents", JsonArray(it.map(::JsonPrimitive))) }
        }
      ).toString()
  }
}
