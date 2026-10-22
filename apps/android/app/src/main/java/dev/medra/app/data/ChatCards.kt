package dev.medra.app.data

import java.net.URI
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Something an agent did in a turn besides making or changing an app, as the conversation shows it: a note written, a
 * reminder set, a search done (the server's `card` event, services/README.md). Kept with the turn, so it comes back with
 * the conversation.
 */
@Serializable
sealed interface ChatCard {
  /**
   * A note written ([made]) or added to, with its first line as it is now and what the agent remembered: [added], the line it
   * wrote, at [at] in the note (from 0), where a tap opens it.
   */
  @Serializable @SerialName("note") data class Note(val name: String, val line: String, val made: Boolean, val added: String? = null, val at: Int? = null) : ChatCard

  /** An app's reminder turned on, moved or turned off. A tap opens the app. */
  @Serializable @SerialName("reminder") data class ReminderSet(val app: StoredApp, val on: Boolean, val times: List<String>, val days: List<Int>) : ChatCard

  /** A web search, with the pages its answer came from. */
  @Serializable @SerialName("search") data class Search(val query: String, val sources: List<Source>) : ChatCard

  /** A notification the agent sent to the phone ([sent]), or one held, with why ([reason]: muted, quiet, cap...). */
  @Serializable @SerialName("notification") data class Notice(val title: String, val line: String, val sent: Boolean, val reason: String? = null) : ChatCard

  /**
   * A call to a connector's tool: the service, the tool in words, what was asked ([asked], a line per argument) and what
   * came back ([answer], [cut] when the server kept only its start), and whether it [failed]. It opens in place.
   */
  @Serializable @SerialName("connector") data class ConnectorCall(val connector: String, val tool: String, val asked: List<String>, val answer: String, val cut: Boolean = false, val failed: Boolean = false) : ChatCard

  /** An agent suggests connecting a service from the server's catalog ([id], [title], what it unlocks by language), and why. */
  @Serializable @SerialName("connector_offer") data class ConnectorOffer(val id: String, val title: String, val about: Map<String, String> = emptyMap(), val why: String = "") : ChatCard

  /**
   * An agent proposed or made a change to an agent or a skill (services/src/medra/adapt): its [kind], what it is about
   * ([name]), why, what it takes out and puts in ([diff]) and its [state] when it was written. The card reads the state
   * now and approves, declines or undoes it in place.
   */
  @Serializable @SerialName("change") data class Change(val id: String, val kind: String, val name: String, val why: String, val diff: ChangeDiff, val state: String) : ChatCard

  /** The answer went on with another model ([to]) because the chosen one ([from]) kept failing, and why ([reason]). */
  @Serializable @SerialName("model") data class ModelSwitch(val from: String, val to: String, val reason: String) : ChatCard
}

/** A page a search found: its title and its link. */
@Serializable
data class Source(val title: String, val url: String) {
  /** The site, as a person names it: "example.org" for https://www.example.org/a. */
  val site: String get() = runCatching { URI(url).host }.getOrNull()?.removePrefix("www.").orEmpty().ifEmpty { url }
}

object ChatCards {
  /** The card of a `card` event, or null for a kind this phone does not know or one it cannot read. */
  fun of(o: JsonObject): ChatCard? = runCatching {
    fun text(key: String) = (o[key] as? JsonPrimitive)?.contentOrNull
    when (text("kind")) {
      "note" -> text("name")?.takeIf { it.isNotBlank() }?.let { ChatCard.Note(it, text("line").orEmpty(), (o["made"] as? JsonPrimitive)?.booleanOrNull ?: false, text("added")?.takeIf { a -> a.isNotBlank() }, (o["at"] as? JsonPrimitive)?.intOrNull) }
      "reminder" -> (o["app"] as? JsonObject)?.takeIf { it["id"] != null }?.let { a ->
        val app = MedraAppsClient.app(a)
        ChatCard.ReminderSet(
          StoredApp(app.id, app.name, app.icon, app.templateName),
          on = (o["on"] as? JsonPrimitive)?.booleanOrNull ?: false,
          times = (o["times"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
          days = (o["days"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }.orEmpty(),
        )
      }
      "search" -> {
        val sources = (o["sources"] as? JsonArray)?.mapNotNull { s ->
          val item = s as? JsonObject ?: return@mapNotNull null
          val title = (item["title"] as? JsonPrimitive)?.contentOrNull
          val url = (item["url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
          if (title.isNullOrBlank() || url == null) null else Source(title, url)
        }.orEmpty()
        if (sources.isEmpty()) null else ChatCard.Search(text("query").orEmpty(), sources)
      }
      "notification" -> text("title")?.takeIf { it.isNotBlank() }?.let {
        val sent = (o["sent"] as? JsonPrimitive)?.booleanOrNull ?: false
        ChatCard.Notice(it, text("line").orEmpty(), sent, if (sent) null else text("reason"))
      }
      "connector" -> {
        val connector = text("connector")
        val tool = text("tool")
        if (connector.isNullOrBlank() || tool.isNullOrBlank()) null
        else ChatCard.ConnectorCall(
          connector,
          tool,
          (o["asked"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
          text("answer").orEmpty(),
          (o["cut"] as? JsonPrimitive)?.booleanOrNull ?: false,
          (o["failed"] as? JsonPrimitive)?.booleanOrNull ?: false,
        )
      }
      "connector_offer" -> (o["entry"] as? JsonObject)?.let { entry ->
        val id = (entry["id"] as? JsonPrimitive)?.contentOrNull
        val title = (entry["title"] as? JsonPrimitive)?.contentOrNull
        val about = (entry["about"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty()
        if (id.isNullOrBlank() || title.isNullOrBlank()) null else ChatCard.ConnectorOffer(id, title, about, text("why").orEmpty())
      }
      "change" -> {
        val id = text("id")
        val kind = text("change_kind")
        if (id.isNullOrBlank() || kind.isNullOrBlank()) null
        else {
          val diff = (o["diff"] as? JsonObject)?.let { d ->
            ChangeDiff(
              (d["removed"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
              (d["added"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
              (d["more"] as? JsonPrimitive)?.intOrNull ?: 0,
            )
          } ?: ChangeDiff()
          ChatCard.Change(id, kind, text("name") ?: text("subject").orEmpty(), text("why").orEmpty(), diff, text("state") ?: "proposed")
        }
      }
      "model" -> {
        val from = text("from")
        val to = text("to")
        if (from.isNullOrBlank() || to.isNullOrBlank()) null else ChatCard.ModelSwitch(from, to, text("reason").orEmpty())
      }
      else -> null
    }
  }.getOrNull()

  /** The cards of a turn after another arrives: the same card twice (the log read again) shows once. */
  fun with(cards: List<ChatCard>, next: ChatCard): List<ChatCard> = if (next in cards) cards else cards + next
}
