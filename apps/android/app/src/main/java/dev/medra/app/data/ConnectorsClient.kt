package dev.medra.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * A tool a connector brings: what it does (`read`, or `write`), and the person's [choice] for it, `allow` (Siempre), `ask`
 * (Preguntar) or `deny` (Nunca). [chosen] says the person set it; otherwise it is what its hints say, or `ask` while it is
 * [new] to Medra. [destructive] is the server's word that it deletes or overwrites.
 */
@Serializable
data class ConnectorTool(
  val name: String,
  val title: String,
  val effect: String = "write",
  val choice: String = if (effect == "read") "allow" else "ask",
  val chosen: Boolean = false,
  val new: Boolean = false,
  val destructive: Boolean = false,
)

/** A secret the connector needs, by the name of its variable on the server, and whether the server has it. Never its value. */
@Serializable
data class ConnectorSecret(val name: String, val set: Boolean)

/**
 * An outside service that brings tools over MCP, as the server lists it (services/README.md, "Connectors"). [state] is
 * `off`, `connecting`, `connected`, `needs_sign_in` or `failed`, with [error] saying why; [kind] picks the short guide to
 * set it up. [signsIn] says it signs in with the service in the browser, and [signedIn] whether the server holds a sign-in.
 * [added] says it was added from the phone, so the phone can remove it.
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
  @SerialName("signs_in") val signsIn: Boolean = false,
  @SerialName("signed_in") val signedIn: Boolean = false,
  val added: Boolean = false,
  val catalog: String? = null,
) {
  val connected: Boolean get() = state == "connected"
  val failed: Boolean get() = state == "failed"
  val connecting: Boolean get() = state == "connecting"
  val needsSignIn: Boolean get() = state == "needs_sign_in"
  /** The secrets the server still needs before the connector can start. */
  val missing: List<String> get() = secrets.filter { !it.set }.map { it.name }
}

/**
 * A service the phone can add with a tap, from the server's catalog. [url] is null when it depends on the person (their
 * Home Assistant), and the phone asks for it with [urlHint]. A stdio entry runs a program on the server: [command] is the
 * whole of it, shown before the person says yes. [ownClient] says the service signs in only with the person's own OAuth
 * client, and [hasClient] whether the server has one.
 */
@Serializable
data class CatalogEntry(
  val id: String,
  val title: String,
  val kind: String = "other",
  val transport: String = "http",
  val url: String? = null,
  @SerialName("url_hint") val urlHint: String? = null,
  val about: Map<String, String> = emptyMap(),
  @SerialName("own_client") val ownClient: Boolean = false,
  @SerialName("has_client") val hasClient: Boolean = false,
  val docs: String? = null,
  val added: Boolean = false,
  val command: String? = null,
) {
  /** What it unlocks, in [language] ("es"), or in English. */
  fun aboutIn(language: String): String = about[language] ?: about["en"] ?: about.values.firstOrNull().orEmpty()

  val runsProgram: Boolean get() = transport == "stdio"
}

/** What a request answered: the connector as the server holds it now, or why it did not take it. */
sealed interface ConnectorAnswer {
  data class Done(val connector: Connector) : ConnectorAnswer

  data class Refused(val why: String?) : ConnectorAnswer
}

/** The address to sign in at, in the browser, or none when the connector connected without one. */
sealed interface SignInAnswer {
  data class Open(val url: String) : SignInAnswer

  data class Connected(val connector: Connector?) : SignInAnswer

  data class Refused(val why: String?) : SignInAnswer
}

/** Reads the person's connectors and changes them. Secrets and tokens never travel here. */
class ConnectorsClient(private val connection: Connection = Connection.shared()) {
  /** Every connector; null when the server cannot be reached. */
  suspend fun list(): List<Connector>? =
    connection.request("GET", "/connectors")?.takeIf { it.code == 200 }?.let { runCatching { connectors(it.body) }.getOrNull() }

  /** Changes [name] and answers with the connector as the server holds it now; null when it did not take the change. */
  suspend fun change(name: String, enabled: Boolean? = null, agents: List<String>? = null): Connector? =
    connection.request("POST", "/connectors/$name", changeBody(enabled, agents))?.let(::connector)

  /** Starts it again now. */
  suspend fun reconnect(name: String): Connector? = connection.request("POST", "/connectors/$name/reconnect", "{}")?.let(::connector)

  /** The services the phone can add; null when the server cannot be reached. */
  suspend fun catalog(): List<CatalogEntry>? =
    connection.request("GET", "/connectors/catalog")?.takeIf { it.code == 200 }?.let { runCatching { json.decodeFromString<List<CatalogEntry>>(it.body) }.getOrNull() }

  /** Adds one from the catalog ([catalog], with the [command] the person said yes to for a program) or by its [url]. */
  suspend fun add(catalog: String? = null, url: String? = null, title: String? = null, command: String? = null): ConnectorAnswer =
    answer(connection.request("POST", "/connectors", addBody(catalog, url, title, command)))

  suspend fun remove(name: String): Boolean = connection.request("DELETE", "/connectors/$name")?.code == 200

  /** Sets one tool to `allow`, `ask` or `deny`, or back to what its hints say with null. */
  suspend fun choose(name: String, tool: String, choice: String?): Connector? =
    connection.request("POST", "/connectors/$name/tools/$tool", JsonObject(mapOf("choice" to (choice?.let(::JsonPrimitive) ?: JsonNull))).toString())?.let(::connector)

  suspend fun signIn(name: String): SignInAnswer {
    val reply = connection.request("POST", "/connectors/$name/sign-in", "{}", readTimeoutMillis = 45_000) ?: return SignInAnswer.Refused(null)
    if (reply.code != 200) return SignInAnswer.Refused(MedraAppsClient.errorText(reply.body))
    return signInAnswer(reply.body)
  }

  suspend fun signOut(name: String): Connector? = connection.request("POST", "/connectors/$name/sign-out", "{}")?.let(::connector)

  private fun connector(reply: Reply): Connector? = reply.takeIf { it.code == 200 }?.let { runCatching { json.decodeFromString<Connector>(it.body) }.getOrNull() }

  private fun answer(reply: Reply?): ConnectorAnswer {
    if (reply == null) return ConnectorAnswer.Refused(null)
    return connector(reply)?.let { ConnectorAnswer.Done(it) } ?: ConnectorAnswer.Refused(MedraAppsClient.errorText(reply.body))
  }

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

    fun addBody(catalog: String?, url: String?, title: String?, command: String?): String =
      JsonObject(
        buildMap {
          catalog?.let { put("catalog", JsonPrimitive(it)) }
          url?.takeIf { it.isNotBlank() }?.let { put("url", JsonPrimitive(it.trim())) }
          title?.takeIf { it.isNotBlank() }?.let { put("title", JsonPrimitive(it.trim())) }
          command?.let { put("command", JsonPrimitive(it)) }
        }
      ).toString()

    /** The sign-in route's answer: an https address to open, or the connector when none was needed. */
    fun signInAnswer(body: String): SignInAnswer {
      val o = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return SignInAnswer.Refused(null)
      val url = (o["url"] as? JsonPrimitive)?.contentOrNull
      val connector = (o["connector"] as? JsonObject)?.let { runCatching { json.decodeFromJsonElement(Connector.serializer(), it) }.getOrNull() }
      return when {
        url == null -> SignInAnswer.Connected(connector)
        // Only a page over https is opened; the server lets plain http through only for a test on its own network.
        url.startsWith("https://") || url.startsWith("http://") -> SignInAnswer.Open(url)
        else -> SignInAnswer.Refused(null)
      }
    }
  }
}
