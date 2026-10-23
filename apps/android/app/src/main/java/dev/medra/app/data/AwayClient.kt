package dev.medra.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The question an entry waits on. A permission ([inPlace]) is answered on the home; a question card or a plan opens its conversation. */
@Serializable
data class AwayAsk(
  val id: String,
  val title: String = "",
  val detail: String = "",
  val kind: String? = null,
  @SerialName("in_place") val inPlace: Boolean = false,
)

/** What a tap on an entry opens: a conversation (at [seq] when given), an app, a note (at line [at]), or the home. */
@Serializable
data class AwayOpens(val kind: String, val id: String? = null, val seq: Long? = null, val at: Int? = null)

/** A change to an agent or a skill (services/src/medra/adapt): approved or declined in place, or undone ([actions]). */
@Serializable
data class AwayChange(val id: String, val kind: String = "", val actions: List<String> = emptyList())

/** A routine that failed can be woken again. */
@Serializable
data class AwayRetry(val agent: String, val routine: String)

/**
 * One thing an agent did in the background, as `GET /away` sends it (services/src/medra/wake/away.py): where it came from
 * ([source]: routine, run, delegated, app, note), how much it needs the person ([status]: approval, failed, done, info),
 * a title and a line in the person's language, when, whose it is, and what a tap opens.
 */
@Serializable
data class AwayEntry(
  val id: String,
  val source: String,
  val status: String,
  val title: String = "",
  val line: String = "",
  val at: String = "",
  val agent: String = "general",
  @SerialName("agent_name") val agentName: String? = null,
  @SerialName("agent_icon") val agentIcon: String? = null,
  val opens: AwayOpens = AwayOpens("home"),
  val conversation: String? = null,
  val routine: String? = null,
  val ask: AwayAsk? = null,
  val retry: AwayRetry? = null,
  val icon: String? = null,
  val change: AwayChange? = null,
) {
  val needsYou: Boolean get() = status == "approval"
}

/** The block: [entries] to show, in the server's order, and [earlier], what the person has already seen. */
@Serializable
data class AwayBlock(val entries: List<AwayEntry> = emptyList(), val earlier: List<AwayEntry> = emptyList())

/** Reads the home's "Mientras no estabas" block, says what the person saw, and answers what waits for them. */
class AwayClient(private val connection: Connection = Connection.shared()) {
  /** The block in [language]; null when the server cannot be reached. */
  suspend fun block(language: String): AwayBlock? =
    connection.request("GET", "/away?lang=$language")?.takeIf { it.code == 200 }?.let { runCatching { json.decodeFromString<AwayBlock>(it.body) }.getOrNull() }

  /** The person saw [ids], or opened [conversation]. True when the server kept it. */
  suspend fun seen(ids: List<String>, conversation: String? = null): Boolean =
    connection.request("POST", "/away/seen", seenBody(ids, conversation))?.code in 200..299

  /** Yes or no to the permission an entry waits on. True when the server took the answer (it was still waiting). */
  suspend fun answer(ask: AwayAsk, allow: Boolean): Boolean =
    connection.request("POST", "/approve", AssistantClient.approveBody(ask.id, if (allow) AskReply.Once else AskReply.No))?.takeIf { it.code == 200 }
      ?.let { runCatching { json.parseToJsonElement(it.body).jsonObject["accepted"]?.jsonPrimitive?.booleanOrNull }.getOrNull() } == true

  /** Approves or declines a proposed change, or undoes one made by itself. True when the server took it. */
  suspend fun change(change: AwayChange, action: String): Boolean = ChangesClient(connection).act(change.id, action) != null

  /** Wakes a failed routine again. True when it started. */
  suspend fun retry(retry: AwayRetry): Boolean = RoutinesClient(connection).wake(retry.agent, retry.routine)

  companion object {
    val json = RoutinesClient.json

    fun block(text: String): AwayBlock = json.decodeFromString(text)

    fun seenBody(ids: List<String>, conversation: String?): String =
      JsonObject(buildMap {
        put("ids", JsonArray(ids.map { JsonPrimitive(it) }))
        conversation?.let { put("conversation", JsonPrimitive(it)) }
      }).toString()
  }
}
