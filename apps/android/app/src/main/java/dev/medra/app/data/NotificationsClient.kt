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
  /** What sent it, as the list of sources names it: what "Silenciar esto" turns off. */
  val source: String? = null,
)

/** Who a source belongs to: the app whose reminder it is, or the agent. */
@Serializable
data class SourceOwner(val kind: String = "agent", val id: String = "", val name: String = "", val icon: String? = null)

/**
 * One thing that can notify the person, as `GET /notifications/sources` gives it: an app's reminder, a routine or an agent
 * ([kind]), when it fires in words ([whenWords]), why it exists, and whether it is on. An app's carries its [reminder], so
 * the phone can follow what the server holds.
 */
@Serializable
data class NoticeSource(
  val id: String,
  val kind: String,
  val name: String,
  val icon: String? = null,
  val owner: SourceOwner = SourceOwner(),
  @SerialName("when") val whenWords: String = "",
  val why: String? = null,
  val on: Boolean = false,
  val note: String? = null,
  val reminder: JsonObject? = null,
  /** The morning summary's choice, for its own source (on, the time, the notification). */
  val morning: MorningState? = null,
) {
  /** The app's reminder to schedule on the phone, for an app's source. */
  fun appReminder(): Reminder? = if (kind == "app") Reminder.of(reminder, owner.id) else null
}

/** What the server answered when a source was switched. */
sealed interface SourceAnswer {
  /** The source as read back after the change. */
  data class Done(val source: NoticeSource) : SourceAnswer
  /** The server has no such source (a deleted app, an agent let go). */
  data object Gone : SourceAnswer
  /** The server could not be reached, or did not take it. */
  data object Failed : SourceAnswer
}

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

  /** What the person did with notifications this phone showed (`POST /notifications/outcome`). True when the server took them. */
  suspend fun outcomes(items: List<dev.medra.app.notifications.OutcomeItem>): Boolean =
    items.isEmpty() || connection.request("POST", "/notifications/outcome", outcomeBody(items))?.code in 200..299

  /** Mutes or unmutes [agent]'s notifications. The state the server keeps now, or null when it was not reached. */
  suspend fun mute(agent: String, muted: Boolean): Boolean? =
    connection.request("POST", "/agents/$agent/notifications", JsonObject(mapOf("muted" to JsonPrimitive(muted))).toString())
      ?.takeIf { it.code in 200..299 }
      ?.let { runCatching { Json.parseToJsonElement(it.body).jsonObject["muted"]?.jsonPrimitive?.booleanOrNull }.getOrNull() }

  /** Everything that can notify the person, with its words in [lang]; null when the server cannot be reached. */
  suspend fun sources(lang: String): List<NoticeSource>? =
    connection.request("GET", "/notifications/sources?lang=$lang")?.takeIf { it.code == 200 }?.let { runCatching { json.decodeFromString<List<NoticeSource>>(it.body) }.getOrNull() }

  /** Turns one source off or on. The answer holds the source as the server reads it after the change. */
  suspend fun setSource(id: String, on: Boolean, lang: String): SourceAnswer {
    val reply = connection.request("POST", "/notifications/sources?lang=$lang", JsonObject(mapOf("id" to JsonPrimitive(id), "on" to JsonPrimitive(on))).toString())
    return sourceAnswer(reply?.code, reply?.body)
  }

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

    /** `{"outcomes": [{id, what, at}]}`, `at` only when known. */
    fun outcomeBody(items: List<dev.medra.app.notifications.OutcomeItem>): String =
      JsonObject(
        mapOf(
          "outcomes" to JsonArray(
            items.map { o -> JsonObject(buildMap { put("id", JsonPrimitive(o.id)); put("what", JsonPrimitive(o.what)); o.at?.let { put("at", JsonPrimitive(it)) } }) },
          ),
        ),
      ).toString()

    fun notices(text: String): List<AgentNotice> = json.decodeFromString(text)

    fun sources(text: String): List<NoticeSource> = json.decodeFromString(text)

    /** A reply to a switch, read: 404 is a source the server no longer has; anything unreadable is a failure. */
    fun sourceAnswer(code: Int?, body: String?): SourceAnswer = when {
      code == 404 -> SourceAnswer.Gone
      code != null && code in 200..299 && body != null -> runCatching { SourceAnswer.Done(json.decodeFromString<NoticeSource>(body)) }.getOrDefault(SourceAnswer.Failed)
      else -> SourceAnswer.Failed
    }
  }
}
