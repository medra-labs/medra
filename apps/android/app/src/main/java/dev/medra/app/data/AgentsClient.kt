package dev.medra.app.data

import dev.medra.app.settings.AssistantSettings
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
)

/** What an agent reads, where it runs and what it keeps, as its tools say (never more). */
data class Offer(val reads: List<String> = emptyList(), val writes: List<String> = emptyList(), val runs: List<String> = emptyList(), val keeps: String = "stays")

/** What came of a call that changes something. */
enum class Outcome { Done, Conflict, Gone, Unreachable }

/** Reads and changes the agents the person has. */
class AgentsClient(private val settings: AssistantSettings = AssistantSettings()) {
  /** Every agent, the person's and the ones that could be hired. Null when the assistant cannot be reached. */
  suspend fun list(): List<Agent>? = call("GET", "/agents")?.takeIf { it.first == 200 }?.let { runCatching { agents(it.second) }.getOrNull() }

  /** One agent, for the header of its conversation. Null when it is not the person's any more or the assistant cannot be reached. */
  suspend fun get(id: String): Agent? = call("GET", "/agents/$id")?.takeIf { it.first == 200 }?.let { runCatching { agent(it.second) }.getOrNull() }

  /** Hires [template] with the server's default term, or for [days] when given. */
  suspend fun hire(template: String, days: Int? = null): Outcome =
    outcome(call("POST", "/agents/hire", JsonObject(buildMap { put("template", JsonPrimitive(template)); days?.let { put("days", JsonPrimitive(it)) } }).toString()))

  /** Changes the term and the autonomy in place. [days] counts from today and null means no end; [changeTerm] false leaves the term alone. */
  suspend fun terms(id: String, autonomy: String? = null, days: Int? = null, changeTerm: Boolean = false): Outcome =
    outcome(call("POST", "/agents/$id/terms", termsBody(autonomy, days, changeTerm)))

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
    withContext(Dispatchers.IO) {
      try {
        val connection = (URL("${settings.baseUrl()}$path").openConnection() as HttpURLConnection).apply {
          requestMethod = method
          connectTimeout = 10_000
          readTimeout = 10_000
          if (body != null) {
            doOutput = true
            setRequestProperty("content-type", "application/json")
          }
        }
        try {
          if (body != null) connection.outputStream.use { it.write(body.toByteArray()) }
          val code = connection.responseCode
          code to (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally {
          connection.disconnect()
        }
      } catch (e: java.io.IOException) {
        null
      }
    }

  companion object {
    fun termsBody(autonomy: String?, days: Int?, changeTerm: Boolean): String =
      JsonObject(
        buildMap {
          autonomy?.let { put("autonomy", JsonPrimitive(it)) }
          if (changeTerm) put("days", days?.let { JsonPrimitive(it) } ?: JsonNull)
        },
      ).toString()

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
      )

    private fun offer(o: JsonObject): Offer {
      fun list(key: String) = (o[key] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
      return Offer(list("reads"), list("writes"), list("runs"), o["keeps"]?.jsonPrimitive?.contentOrNull ?: "stays")
    }
  }
}
