package dev.medra.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** An agent as the backend lists it (services/README.md). [hired] is false for a template that could be hired. */
data class Agent(
  val id: String,
  val name: String,
  val icon: String,
  val role: String,
  val hired: Boolean = true,
  /** The agent that is always there: it cannot be paused or let go. */
  val core: Boolean = false,
  val paused: Boolean = false,
  /** The last day of the hire as `YYYY-MM-DD`, or null when it has no end. */
  val ends: String? = null,
  /** How much it does without asking: a mode the backend names (`ask`, `act`), or `custom`. Null for a template. */
  val autonomy: String? = null,
  /** A conversation with it is being answered right now. */
  val working: Boolean = false,
  /** The last thing it said, as one line. */
  val said: String? = null,
  /** How many days the server's default term lasts, for the choice that starts a term again. Null when a hire never ends by default. */
  val defaultDays: Int? = null,
  /** What an offer says of itself. Null for the agents that are already the person's. */
  val offer: Offer? = null,
  /** The person muted its notifications: what it sends is held on the server and logged. */
  val muted: Boolean = false,
  /** The ids of the person's apps it reaches, or null for all of them (services/src/medra/apps/reach.py). */
  val apps: List<String>? = null,
)

/** What an agent reads, where it runs and what it keeps, as its tools say (never more). */
data class Offer(val reads: List<String> = emptyList(), val writes: List<String> = emptyList(), val runs: List<String> = emptyList(), val keeps: String = "stays")

/** What came of a call that changes something. */
enum class Outcome { Done, Conflict, Gone, Unreachable }

/** Reads and changes the agents the person has. */
class AgentsClient(private val connection: Connection = Connection.shared()) {
  /** Every agent, the person's and the ones that could be hired. Null when the assistant cannot be reached. */
  suspend fun list(): List<Agent>? = call("GET", "/agents?lang=${language()}")?.takeIf { it.first == 200 }?.let { runCatching { agents(it.second) }.getOrNull() }

  /** One agent, for the header of its conversation. Null when it is not the person's any more or the assistant cannot be reached. */
  suspend fun get(id: String): Agent? = call("GET", "/agents/$id?lang=${language()}")?.takeIf { it.first == 200 }?.let { runCatching { agent(it.second) }.getOrNull() }

  /** Hires [template] with the server's default term, or for [days] when given. */
  suspend fun hire(template: String, days: Int? = null): Outcome =
    outcome(call("POST", "/agents/hire", JsonObject(buildMap { put("template", JsonPrimitive(template)); days?.let { put("days", JsonPrimitive(it)) } }).toString()))

  /** Changes the term and the autonomy in place. [days] counts from today and null means no end; [changeTerm] false leaves the term alone. */
  suspend fun terms(id: String, autonomy: String? = null, days: Int? = null, changeTerm: Boolean = false): Outcome =
    outcome(call("POST", "/agents/$id/terms", termsBody(autonomy, days, changeTerm)))

  /** Which apps the agent reaches: the ones in [apps], or all of them when null. */
  suspend fun setApps(id: String, apps: List<String>?): Outcome = outcome(call("POST", "/agents/$id/apps", appsBody(apps)))

  suspend fun pause(id: String): Outcome = outcome(call("POST", "/agents/$id/pause", "{}"))

  suspend fun resume(id: String): Outcome = outcome(call("POST", "/agents/$id/resume", "{}"))

  /** Ends the hire. What the agent made stays. */
  suspend fun release(id: String): Outcome = outcome(call("POST", "/agents/$id/release", "{}"))

  private fun outcome(response: Pair<Int, String>?): Outcome =
    when (response?.first) {
      null -> Outcome.Unreachable
      in 200..299 -> Outcome.Done
      404 -> Outcome.Gone
      else -> Outcome.Conflict
    }

  private suspend fun call(method: String, path: String, body: String? = null): Pair<Int, String>? =
    connection.request(method, path, body)?.let { it.code to it.body }

  companion object {
    /** The phone's language, so the server says each agent's role in it (the app's own language when one is set). */
    fun language(): String = java.util.Locale.getDefault().language

    fun termsBody(autonomy: String?, days: Int?, changeTerm: Boolean): String =
      JsonObject(
        buildMap {
          autonomy?.let { put("autonomy", JsonPrimitive(it)) }
          if (changeTerm) put("days", days?.let { JsonPrimitive(it) } ?: JsonNull)
        },
      ).toString()

    fun appsBody(apps: List<String>?): String =
      JsonObject(mapOf("apps" to (apps?.let { list -> kotlinx.serialization.json.JsonArray(list.map { JsonPrimitive(it) }) } ?: JsonNull))).toString()

    fun agents(text: String): List<Agent> = Json.parseToJsonElement(text).jsonArray.map { agent(it.jsonObject) }

    fun agent(text: String): Agent = agent(Json.parseToJsonElement(text).jsonObject)

    /** `GET /agents/{id}` has no `hired` or `core`: an agent the person can open is theirs. */
    private fun agent(o: JsonObject): Agent =
      Agent(
        id = o.getValue("id").jsonPrimitive.content,
        name = o.getValue("name").jsonPrimitive.content,
        icon = o["icon"]?.jsonPrimitive?.contentOrNull ?: "bot",
        role = o["role"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        hired = o["hired"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: true,
        core = o["core"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
        paused = o["state"]?.jsonPrimitive?.contentOrNull == "paused",
        ends = o["ends"]?.jsonPrimitive?.contentOrNull,
        autonomy = o["autonomy"]?.jsonPrimitive?.contentOrNull,
        working = o["working"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
        said = o["said"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
        defaultDays = o["default_days"]?.jsonPrimitive?.intOrNull,
        offer = (o["offer"] as? JsonObject)?.let { offer(it) },
        muted = o["muted"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
        apps = (o["apps"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull },
      )

    private fun offer(o: JsonObject): Offer {
      fun list(key: String) = (o[key] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
      return Offer(list("reads"), list("writes"), list("runs"), o["keeps"]?.jsonPrimitive?.contentOrNull ?: "stays")
    }
  }
}
