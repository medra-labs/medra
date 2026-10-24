package dev.medra.app.data

import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** A phone permission an offer needs, by the server's name, with its words in the person's language. */
@Serializable
data class OfferNeed(val permission: String, val label: String = "")

/**
 * One thing Medra offers to add (`GET /offers`, services/README.md, "Offers"): the morning summary, the adviser, a learner
 * or a signal. It says what it does ([what]) and what it needs: the phone permissions to grant first ([permissions], with
 * their words in [needs]) and the signals it turns on.
 */
@Serializable
data class AddOffer(
  val id: String,
  val kind: String,
  val title: String = "",
  val what: String = "",
  val needs: List<OfferNeed> = emptyList(),
  val signals: List<String> = emptyList(),
  val permissions: List<String> = emptyList(),
  val learner: String? = null,
  val agent: String? = null,
)

@Serializable
private data class OffersReply(val offers: List<AddOffer> = emptyList())

/** One fact of "Lo que sé de ti" (`GET /learning`): its words, where it came from, how sure, when it was seen. */
@Serializable
data class Fact(
  val id: String,
  val kind: String,
  val text: String = "",
  /** Where it came from, in words: "de 12 noches". */
  val from: String = "",
  val value: JsonObject = JsonObject(emptyMap()),
  @SerialName("learned_value") val learnedValue: JsonObject = JsonObject(emptyMap()),
  val confidence: Double? = null,
  val sources: List<String> = emptyList(),
  val evidence: JsonElement? = null,
  @SerialName("first_seen") val firstSeen: String? = null,
  @SerialName("last_seen") val lastSeen: String? = null,
  val corrected: Boolean = false,
)

/** A learner: whether the person turned it on, the signals it reads, and whether it runs (on, and every signal on). */
@Serializable
data class LearnerRow(val name: String, val on: Boolean = false, val signals: List<String> = emptyList(), val runs: Boolean = false)

@Serializable
data class Learning(
  val facts: List<Fact> = emptyList(),
  val forgotten: List<String> = emptyList(),
  @SerialName("forgotten_kinds") val forgottenKinds: List<String> = emptyList(),
  val learners: List<LearnerRow> = emptyList(),
  val note: String = "",
)

/** One kind of signal as the server keeps it (`GET /signals`). */
@Serializable
data class SignalRow(
  val kind: String,
  val on: Boolean = false,
  @SerialName("retention_days") val retentionDays: Int = 0,
  val permission: String = "",
  val days: Int = 0,
  @SerialName("last_day") val lastDay: String? = null,
  /** What turning it off does with what was kept, as the person chose to remember it: delete it (true), keep it (false), or ask (null). */
  @SerialName("delete_on_off") val deleteOnOff: Boolean? = null,
)

/**
 * Turning a signal off, by what the person remembered (docs/DECISIONS.md, "The phone side of the 2026-10-23 answers"):
 * with nothing remembered the phone asks whether to delete what was kept ([Ask]); with a remembered answer it just turns it
 * off and the server follows that answer ([Send]).
 */
sealed interface SignalOff {
  data object Ask : SignalOff
  data class Send(val remembered: Boolean) : SignalOff

  companion object {
    fun of(row: SignalRow): SignalOff = row.deleteOnOff?.let { Send(it) } ?: Ask
  }
}

@Serializable
data class SignalsState(val enabled: Boolean = false, val kinds: List<SignalRow> = emptyList())

/** Where something Medra knows came from (`memory/view.py`): a kind of `memory.book.SOURCES`, its id and the agent. */
@Serializable
data class KnownOrigin(val kind: String = "", val id: String? = null, val agent: String? = null)

/**
 * One thing Medra knows about the person, in the one shape of `GET /memory/about` (services/README.md, "Memory"): a fact,
 * a preference, a line of a note, a proposal or a place, with its origin, while it held, its state and what it offers.
 * [context] holds what only its kind has (the note of a line, the value of a fact, the visits of a place).
 */
@Serializable
data class KnownItem(
  val kind: String,
  val id: String,
  val text: String = "",
  val origin: KnownOrigin? = null,
  @SerialName("valid_from") val validFrom: String? = null,
  @SerialName("valid_until") val validUntil: String? = null,
  val state: String = "",
  val actions: List<String> = emptyList(),
  val context: JsonObject = JsonObject(emptyMap()),
) {
  /** A value of [context] as text, or null when it has none. */
  fun says(key: String): String? = (context[key] as? JsonPrimitive)?.takeUnless { it is kotlinx.serialization.json.JsonNull }?.content

  /** The same item across the view: a kind's ids are its own. */
  val key: String get() = "$kind:$id:$state"
}

/** One section of the view: its id (`facts`, `places`...), its title in the person's language and its items. */
@Serializable
data class KnownSection(val id: String, val kind: String? = null, val kinds: List<String> = emptyList(), val title: String = "", val items: List<KnownItem> = emptyList(), val total: Int = 0, val more: Boolean = false)

@Serializable
data class About(val sections: List<KnownSection> = emptyList())

/** What an action on a [KnownItem] answered: the item as the server read it back (none after some forgets). */
data class Acted(val item: KnownItem?)

@Serializable
private data class ActedReply(val item: KnownItem? = null)

/** A proposal for the person's notes as the server decided it: its state now and, once accepted, the line as written. */
@Serializable
data class ProposalBack(val id: String = "", val op: String = "", val state: String = "", val applied: String? = null)

/**
 * What the person's answer to a proposal ([LearningApi.decide]) answered: the proposal as decided and, after an accept, the
 * note's line as the view reads it back (the one in the history after "Ya no vale").
 */
@Serializable
data class Decided(val proposal: ProposalBack = ProposalBack(), val item: KnownItem? = null)

/** What "Lo que sé de ti" and the offers read and change, so the screens can be tested without a server. */
interface LearningApi {
  /** Everything Medra knows, by section (`GET /memory/about`); null when the server does not have the view or was not reached. */
  suspend fun about(): About? = null

  /**
   * Does [action] to [item] (`correct` with [text] or, for a place, the [value] of one of its choices, `invalidate`,
   * `restore`, `forget`, `not_place`); what it read back, or null when not taken.
   */
  suspend fun act(item: KnownItem, action: String, text: String? = null, value: String? = null): Acted? = null

  /**
   * The person's [answer] (`accept` or `reject`) to a proposal for their notes (`POST /memory/proposals/{id}/{answer}`),
   * accepted with their own [text] when they edited it. What the server read back, or null when not taken.
   */
  suspend fun decide(item: KnownItem, answer: String, text: String? = null): Decided? = null

  suspend fun offers(): List<AddOffer>?
  /** Accepts an offer; the offers left after it, or null when the server did not take it. */
  suspend fun accept(id: String): List<AddOffer>?
  suspend fun dismiss(id: String): List<AddOffer>?
  suspend fun learning(): Learning?
  suspend fun signals(): SignalsState?
  /** Turns a kind of signal on or off; its row as read back, or null. */
  suspend fun setSignal(kind: String, on: Boolean): SignalRow?

  /**
   * Turns a kind of signal off: [delete] what was kept or not (null: as the remembered answer says), and [remember] that
   * answer for next time. Its row as read back, or null.
   */
  suspend fun signalOff(kind: String, delete: Boolean?, remember: Boolean): SignalRow? = setSignal(kind, false)

  /** Forgets the remembered answer for turning [kind] off, so the next time asks again. True when the server kept it. */
  suspend fun forgetOffAnswer(kind: String): Boolean = false
  suspend fun setLearner(name: String, on: Boolean): LearnerRow?
  /** The person's words for a fact; the fact as read back, or null. Empty words go back to what was learned. */
  suspend fun correct(id: String, text: String): Fact?
  suspend fun forget(id: String): Boolean
  suspend fun allow(id: String): Boolean
  suspend fun forgetKind(kind: String): Boolean
  suspend fun allowKind(kind: String): Boolean
}

/** The learning endpoints of the person's server (services/README.md, "Learning from the person" and "Offers"). */
class LearningClient(private val connection: Connection = Connection.shared(), private val language: () -> String = { Locale.getDefault().language }) : LearningApi {
  private fun lang() = "lang=${language()}"

  override suspend fun offers(): List<AddOffer>? = connection.request("GET", "/offers?${lang()}")?.ok()?.let { offersOf(it) }

  override suspend fun accept(id: String): List<AddOffer>? = connection.request("POST", "/offers/$id/accept?${lang()}", "{}")?.ok()?.let { offersOf(it) }

  override suspend fun dismiss(id: String): List<AddOffer>? = connection.request("POST", "/offers/$id/dismiss?${lang()}", "{}")?.ok()?.let { offersOf(it) }

  override suspend fun about(): About? = connection.request("GET", "/memory/about?${lang()}")?.ok()?.let { runCatching { json.decodeFromString<About>(it) }.getOrNull() }

  override suspend fun act(item: KnownItem, action: String, text: String?, value: String?): Acted? {
    val body = JsonObject(listOfNotNull(text?.let { "text" to JsonPrimitive(it) }, value?.let { "value" to JsonPrimitive(it) }).toMap()).toString()
    val path = "/memory/about/${pathPart(item.kind)}/${pathPart(item.id)}/${pathPart(action)}?${lang()}"
    return connection.request("POST", path, body)?.ok()?.let { runCatching { Acted(json.decodeFromString<ActedReply>(it).item) }.getOrNull() }
  }

  override suspend fun decide(item: KnownItem, answer: String, text: String?): Decided? {
    val body = JsonObject(if (text != null) mapOf("text" to JsonPrimitive(text)) else emptyMap()).toString()
    return connection.request("POST", "/memory/proposals/${pathPart(item.id)}/${pathPart(answer)}?${lang()}", body)?.ok()?.let { runCatching { json.decodeFromString<Decided>(it) }.getOrNull() }
  }

  override suspend fun learning(): Learning? = connection.request("GET", "/learning?${lang()}")?.ok()?.let { runCatching { json.decodeFromString<Learning>(it) }.getOrNull() }

  override suspend fun signals(): SignalsState? = connection.request("GET", "/signals")?.ok()?.let { runCatching { json.decodeFromString<SignalsState>(it) }.getOrNull() }

  override suspend fun setSignal(kind: String, on: Boolean): SignalRow? =
    connection.request("POST", "/signals/kinds/$kind", onBody(on))?.ok()?.let { runCatching { json.decodeFromString<SignalRow>(it) }.getOrNull() }

  override suspend fun signalOff(kind: String, delete: Boolean?, remember: Boolean): SignalRow? =
    connection.request("POST", "/signals/kinds/$kind", offBody(delete, remember))?.ok()?.let { runCatching { json.decodeFromString<SignalRow>(it) }.getOrNull() }

  override suspend fun forgetOffAnswer(kind: String): Boolean =
    connection.request("POST", "/settings/learning.$kind.delete_on_off", JsonObject(mapOf("value" to kotlinx.serialization.json.JsonNull)).toString())?.code in 200..299

  override suspend fun setLearner(name: String, on: Boolean): LearnerRow? =
    connection.request("POST", "/learning/learners/$name", onBody(on))?.ok()?.let { runCatching { json.decodeFromString<LearnerRow>(it) }.getOrNull() }

  override suspend fun correct(id: String, text: String): Fact? =
    connection.request("POST", "/learning/facts/$id?${lang()}", JsonObject(mapOf("text" to JsonPrimitive(text))).toString())?.ok()?.let { runCatching { json.decodeFromString<Fact>(it) }.getOrNull() }

  override suspend fun forget(id: String): Boolean = connection.request("POST", "/learning/facts/$id/forget?${lang()}", "{}")?.code in 200..299

  override suspend fun allow(id: String): Boolean = connection.request("POST", "/learning/facts/$id/allow", "{}")?.code in 200..299

  override suspend fun forgetKind(kind: String): Boolean = connection.request("POST", "/learning/kinds/$kind/forget?${lang()}", "{}")?.code in 200..299

  override suspend fun allowKind(kind: String): Boolean = connection.request("POST", "/learning/kinds/$kind/allow", "{}")?.code in 200..299

  /** Sends a batch of signals; the server's answer, or null when it was not reached or refused the whole batch. */
  suspend fun send(batch: JsonObject): JsonObject? =
    connection.request("POST", "/signals", batch.toString(), readTimeoutMillis = 30_000)?.ok()?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }

  private fun Reply.ok(): String? = body.takeIf { code in 200..299 }

  companion object {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    fun offersOf(text: String): List<AddOffer>? = runCatching { json.decodeFromString<OffersReply>(text).offers }.getOrNull()

    /** One piece of a path, encoded: a note line's id holds the note's name, which may have spaces and accents. */
    fun pathPart(text: String): String = java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    fun onBody(on: Boolean): String = JsonObject(mapOf("on" to JsonPrimitive(on))).toString()

    /** `{on: false}`, with `delete` and `remember` when the person answered the question; a remembered answer sends neither. */
    fun offBody(delete: Boolean?, remember: Boolean): String =
      JsonObject(
        buildMap {
          put("on", JsonPrimitive(false))
          if (delete != null) {
            put("delete", JsonPrimitive(delete))
            if (remember) put("remember", JsonPrimitive(true))
          }
        },
      ).toString()
  }
}
