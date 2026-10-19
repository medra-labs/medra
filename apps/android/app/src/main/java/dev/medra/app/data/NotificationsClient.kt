package dev.medra.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What a notification's tap opens: a conversation, an app or Medra's home ([kind]), and which one ([id]). */
@Serializable
data class NoticeOpens(val kind: String = "home", val id: String? = null)

/** A notification an agent sent, as `GET /notifications/pending` gives it (services/README.md, "Notifications"). */
@Serializable
data class AgentNotice(
  val id: String,
  val title: String,
  val line: String = "",
  val agent: String? = null,
  @SerialName("agent_name") val agentName: String = "",
  @SerialName("agent_icon") val agentIcon: String = "bot",
  /** `normal` makes a sound; `quiet` only shows in the list. */
  val importance: String = "normal",
  val opens: NoticeOpens = NoticeOpens(),
  val at: String = "",
)

/** Whether the person set up a push server, and whether this phone gave it an address. */
@Serializable
data class PushState(val enabled: Boolean = false, val server: String? = null, val registered: Boolean = false)

/** Fetches what agents sent, says what this phone showed, mutes an agent, and gives the server this phone's push address. */
class NotificationsClient(private val connection: Connection = Connection.shared()) {
  /** What this phone has not shown yet, oldest first; null when the server cannot be reached. */
  suspend fun pending(): List<AgentNotice>? =
    connection.request("GET", "/notifications/pending")?.takeIf { it.code == 200 }?.let { runCatching { json.decodeFromString<List<AgentNotice>>(it.body) }.getOrNull() }

  /** This phone showed [ids]: the server never gives them to it again. True when it was told. */
  suspend fun delivered(ids: List<String>): Boolean =
    ids.isEmpty() || connection.request("POST", "/notifications/delivered", deliveredBody(ids))?.code in 200..299

  /** Mutes or unmutes [agent]'s notifications. The state the server keeps now, or null when it was not reached. */
  suspend fun mute(agent: String, muted: Boolean): Boolean? =
    connection.request("POST", "/agents/$agent/notifications", JsonObject(mapOf("muted" to JsonPrimitive(muted))).toString())
      ?.takeIf { it.code in 200..299 }
      ?.let { runCatching { Json.parseToJsonElement(it.body).jsonObject["muted"]?.jsonPrimitive?.booleanOrNull }.getOrNull() }

  suspend fun pushState(): PushState? =
    connection.request("GET", "/notifications/push")?.takeIf { it.code == 200 }?.let { runCatching { json.decodeFromString<PushState>(it.body) }.getOrNull() }

  /** Gives the server this phone's UnifiedPush address. */
  suspend fun register(endpoint: String): Boolean =
    connection.request("POST", "/notifications/push", JsonObject(mapOf("endpoint" to JsonPrimitive(endpoint))).toString())?.code in 200..299

  /** This phone has no push address any more. */
  suspend fun forget(): Boolean = connection.request("DELETE", "/notifications/push")?.code in 200..299

  companion object {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    fun deliveredBody(ids: List<String>): String = JsonObject(mapOf("ids" to JsonArray(ids.map { JsonPrimitive(it) }))).toString()

    fun notices(text: String): List<AgentNotice> = json.decodeFromString(text)
  }
}
