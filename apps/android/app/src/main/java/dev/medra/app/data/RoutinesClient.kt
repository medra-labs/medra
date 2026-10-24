package dev.medra.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * When a routine wakes, as the server keeps it (services/README.md, "Routines"): `day` and `weekdays` at [at], `hours` every
 * [every] hours from [start] to [end], or a [cron] expression.
 */
@Serializable
data class Schedule(
  val kind: String,
  val at: String? = null,
  val every: Int? = null,
  val start: String? = null,
  val end: String? = null,
  val cron: String? = null,
)

/**
 * An event a routine listens to: its [kind] (`note_written`, `app_entry`, `conversation_ended`, `live_app_refreshed`,
 * `visit_ended`, `notification`), narrowed by [match] and, for a notification, to the ones the router sent to the routine's
 * agent ([routed]).
 */
@Serializable
data class EventRule(val kind: String, val match: Map<String, String> = emptyMap(), val routed: Boolean = false)

/** What woke a routine: a slot of its schedule (`time`), an event, or the person (`manual`). */
@Serializable
data class Trigger(
  val kind: String,
  val slot: String? = null,
  /** How many slots before [slot] were missed while the server was down; they ran as this one wake. */
  val missed: Int = 0,
  val event: String? = null,
  val detail: Map<String, String> = emptyMap(),
)

/**
 * One wake of a routine, as the log has it: what woke it, when, how it ended ([outcome]: `running`, `waiting`, `done`,
 * `error`, `stopped`, `interrupted` or `skipped` with a [reason]), the first line it said and the steps it took.
 */
@Serializable
data class Wake(
  val id: String,
  val agent: String,
  val routine: String,
  val name: String = "",
  val trigger: Trigger,
  val at: String,
  val conversation: String,
  val outcome: String,
  val reason: String? = null,
  val summary: String? = null,
  val did: List<String> = emptyList(),
  /** The question it waits on, when [outcome] is `waiting`. */
  val question: String? = null,
  @SerialName("agent_name") val agentName: String? = null,
  @SerialName("agent_icon") val agentIcon: String? = null,
  /** Set when the router sent the event that woke it: it can be corrected (`POST /router/corrections`). */
  val correct: WakeCorrect? = null,
) {
  val ran: Boolean get() = outcome != "skipped"
  val waiting: Boolean get() = outcome == "waiting"
}

@Serializable
data class Routine(
  val id: String,
  val agent: String,
  val name: String,
  val prompt: String,
  val schedule: Schedule? = null,
  val events: List<EventRule> = emptyList(),
  val paused: Boolean = false,
  val conversation: String,
  /** The cron expression the schedule stands for. */
  val cron: String? = null,
  /** When it wakes next by its schedule, after quiet hours; null without one or while paused. */
  val next: String? = null,
  /** Its last wake. */
  val last: Wake? = null,
  /** Its schedule's kind is an advanced one (the server's `wake_advanced_schedules`): the editor keeps it under Avanzado. */
  val advanced: Boolean = false,
)

/** One kind of schedule as the server lists it (`GET /routines/schedules`): its name, its fields and whether it is advanced. */
@Serializable
data class ScheduleKind(val kind: String, val fields: List<String> = emptyList(), val advanced: Boolean = false)

@Serializable
private data class ScheduleKinds(val schedules: List<ScheduleKind> = emptyList())

/** What came of a change: done, refused with the server's words, or the server was not reached. */
sealed interface RoutineResult {
  data class Saved(val routine: Routine) : RoutineResult
  data class Refused(val why: String) : RoutineResult
  data object Unreachable : RoutineResult
}

/** Reads and changes an agent's routines and the log of their wakes. */
class RoutinesClient(private val connection: Connection = Connection.shared()) {
  /** Every kind of schedule the server knows, in order, with which are advanced; null when it cannot be read. */
  suspend fun schedules(): List<ScheduleKind>? = get("/routines/schedules")?.let { runCatching { json.decodeFromString<ScheduleKinds>(it).schedules }.getOrNull() }

  /** The agent's routines; null when the server cannot be reached. */
  suspend fun list(agent: String): List<Routine>? = get("/agents/$agent/routines")?.let { runCatching { json.decodeFromString<List<Routine>>(it) }.getOrNull() }

  suspend fun create(agent: String, body: String): RoutineResult = saved(connection.request("POST", "/agents/$agent/routines", body))

  suspend fun update(agent: String, id: String, body: String): RoutineResult = saved(connection.request("POST", "/agents/$agent/routines/$id", body))

  suspend fun delete(agent: String, id: String): Boolean = connection.request("DELETE", "/agents/$agent/routines/$id")?.code in 200..299

  /** Wakes it now, by hand. True when it started. */
  suspend fun wake(agent: String, id: String): Boolean =
    connection.request("POST", "/agents/$agent/routines/$id/wake", "{}")?.takeIf { it.code in 200..299 }?.let { runCatching { json.decodeFromString<Wake>(it.body).ran }.getOrNull() } ?: false

  /** The log, newest first, for one agent or all of them. */
  suspend fun log(agent: String? = null, limit: Int = 100): List<Wake>? =
    get("/wakes?limit=$limit" + (agent?.let { "&agent=$it" } ?: ""))?.let { runCatching { json.decodeFromString<List<Wake>>(it) }.getOrNull() }

  /** What routines did lately, for the home's block. */
  suspend fun away(): List<Wake>? = get("/wakes/away")?.let { runCatching { json.decodeFromString<List<Wake>>(it) }.getOrNull() }

  private suspend fun get(path: String): String? = connection.request("GET", path)?.takeIf { it.code == 200 }?.body

  private fun saved(reply: Reply?): RoutineResult =
    when {
      reply == null -> RoutineResult.Unreachable
      reply.code in 200..299 -> runCatching { RoutineResult.Saved(json.decodeFromString<Routine>(reply.body)) }.getOrDefault(RoutineResult.Unreachable)
      else -> RoutineResult.Refused(detailOf(reply.body))
    }

  companion object {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = false }

    /** The words of a refusal, `{"detail": "..."}`, or the body as it came. */
    fun detailOf(body: String): String =
      runCatching { (Json.parseToJsonElement(body).jsonObject["detail"])?.jsonPrimitive?.contentOrNull }.getOrNull() ?: body.take(200)

    fun routines(text: String): List<Routine> = json.decodeFromString(text)

    fun wakes(text: String): List<Wake> = json.decodeFromString(text)
  }
}
