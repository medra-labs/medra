package dev.medra.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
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
  /** What its model turn is told; null for a routine of fixed steps only. */
  val prompt: String? = null,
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
  /** Its fixed steps and fallback as the server keeps them: a value changed in place is sent back inside them. */
  val steps: JsonArray = JsonArray(emptyList()),
  val fallback: JsonArray = JsonArray(emptyList()),
  val prepare: JsonObject? = null,
  /** An agent proposed it: it stays off until the person taps Activar. */
  val proposed: Boolean = false,
  /** The plan card of a routine with steps (services/src/medra/wake/plan.py); null for one with only a prompt. */
  val plan: Plan? = null,
  /** How its last run of steps went, for its one line ("Hoy 7:12 · bien"). */
  @SerialName("last_run") val lastRun: LastRun? = null,
  /** What starts it, as the server keeps it; its old [schedule] and [events] come after these in [whenSaid]. */
  @SerialName("when") val triggers: JsonArray = JsonArray(emptyList()),
  /** "Cuándo": each thing that starts it, in the person's words (services wake/triggers.py, `said`). */
  @SerialName("when_said") val whenSaid: List<String> = emptyList(),
  /** "Solo si": whether all or any must hold, and each check in words; null without checks. */
  @SerialName("only_if_said") val onlyIfSaid: OnlyIfSaid? = null,
  /** What keeps it from being activated (wake/admit.py): each with what to turn on and where. */
  val problems: List<CardNeed> = emptyList(),
  /** What the card says without keeping it from being activated: battery optimisation, a step late without push. */
  val warnings: List<CardNeed> = emptyList(),
  /** "Terminada", why it paused itself, or what it waits for; null when it runs as usual. */
  @SerialName("status_said") val statusSaid: String? = null,
  /** "Hasta el …", when it ends by itself on a day. */
  @SerialName("until_said") val untilSaid: String? = null,
  /** Set when it ended by itself (its once slot ran, or its last day passed). */
  val finished: String? = null,
  /** What the turn of a thinking agent's routine keeps between runs; the person reads, edits or clears it. */
  val notes: String = "",
  /** The template it was made from, with its version and the values given. */
  val template: TemplateRef? = null,
  /** A newer version of that template, offered on the card and never applied by itself. */
  @SerialName("template_newer") val templateNewer: Int? = null,
  /** "Se hace en el móvil": it runs on the phone by itself, with no connection. */
  @SerialName("on_phone_said") val onPhoneSaid: String? = null,
  /** What a text of it may use, by name, for the "+ dato" chip. */
  val data: List<DataField> = emptyList(),
  /** Why Medra proposed it by itself, when it saw a repeat. */
  val origin: Origin? = null,
  /** The app it fills (docs/plans/agent-filled-apps.md), by id; null for a routine that fills none. */
  val fills: String? = null,
  /** What it reads before it runs, by source (services wake/reads.py: `weather_here`, `calendar_today`...). */
  val reads: List<String> = emptyList(),
  /** How it fills its app: whether opening the app wakes it, when it notifies, until when a fill is current. */
  val fill: RoutineFill? = null,
)

/**
 * How a routine fills its app (services wake/routines.py, `FillOptions`): [onOpen] wakes it when the app is opened and its
 * newest fill is old, [notify] is `always`, `changed` or `never` (null: the server's `fill.notify_default`), [important]
 * are the sections whose change notifies, and [until] (HH:MM) is when a fill stops being current.
 */
@Serializable
data class RoutineFill(
  @SerialName("on_open") val onOpen: Boolean = false,
  val notify: String? = null,
  val important: List<String> = emptyList(),
  val until: String? = null,
)

/** "Solo si" in words: [all] or any of [lines] must hold, and [said] says which. */
@Serializable
data class OnlyIfSaid(val all: Boolean = true, val said: String = "", val lines: List<String> = emptyList())

/**
 * One thing the card says about a routine (wake/admit.py, `Problem.shown`): in which [part], its [code], what it [need]s,
 * [where] it is turned on, its [text] and the [fix] line in the person's words.
 */
@Serializable
data class CardNeed(
  val part: String = "",
  val code: String = "",
  val need: String? = null,
  val where: String? = null,
  val minutes: Int? = null,
  val text: String = "",
  val fix: String? = null,
)

/** A value a text may use, by its [title] ("hora de fin"); the text keeps the [token] (`{{trigger.ends}}`). */
@Serializable
data class DataField(val token: String, val title: String, @SerialName("from") val source: String = "trigger")

/** The template a routine was made from: its id, its version and the values it was filled with. */
@Serializable
data class TemplateRef(val id: String, val version: Int = 1, val values: JsonObject = JsonObject(emptyMap()))

/** Why Medra proposed a routine: it saw the same change on [seen] of the last [of] [period] (`days`, `nights`, `visits` to [place]). */
@Serializable
data class Origin(val kind: String = "repeat", val pattern: String = "", val key: String = "", val seen: Int = 0, val of: Int = 0, val period: String = "days", val place: String? = null)

/** The plan card: one row per step, what the steps change and read, and "Al terminar" when the routine puts settings back. */
@Serializable
data class Plan(val rows: List<PlanRow> = emptyList(), val changes: List<String> = emptyList(), val reads: List<String> = emptyList(), val restore: String? = null)

/** One typed slot of a template, as "Ideas de rutinas" lists it: its [type] picks its picker; the rest bounds its value. */
@Serializable
data class IdeaSlot(
  val name: String,
  val type: String,
  val label: String = "",
  val default: JsonElement? = null,
  val optional: Boolean = false,
  val picker: String = "",
  val domain: List<String> = emptyList(),
  @SerialName("device_class") val deviceClass: String? = null,
  val min: Int? = null,
  val max: Int? = null,
  @SerialName("max_chars") val maxChars: Int? = null,
)

/** Something an idea needs that is not on yet, in words, and where it is turned on. */
@Serializable
data class MissingSaid(val need: String, val text: String = "", val where: String? = null, val fix: String? = null)

/** What turning on the one missing thing unlocks: how many ideas, and which. */
@Serializable
data class Unlocks(val where: String = "", val fix: String? = null, val ideas: List<String> = emptyList(), val count: Int = 0)

/**
 * One idea of "Ideas de rutinas" (services wake/templates.py, `ideas`): a template with its slots, whether it [state] `works`
 * now, is `one_away` or needs `more`, what is missing in words and what turning it on unlocks. An idea with [opens] is set up
 * elsewhere (the Despertador).
 */
@Serializable
data class RoutineIdea(
  val id: String,
  val version: Int? = null,
  val name: String,
  val about: String = "",
  val state: String = "more",
  val slots: List<IdeaSlot> = emptyList(),
  val missing: List<String> = emptyList(),
  @SerialName("missing_said") val missingSaid: List<MissingSaid> = emptyList(),
  val unlocks: Unlocks? = null,
  val opens: String? = null,
  val data: List<DataField> = emptyList(),
)

/** `GET /routines/ideas`: the ideas in their order, and the person's places by name for a place slot. */
@Serializable
data class RoutineIdeas(val ideas: List<RoutineIdea> = emptyList(), val places: List<String> = emptyList())

/** What one step would have done in "Probar con lo último": `run`, `skip` or `unknown`. */
@Serializable
data class TryLastStep(val index: Int = 0, val kind: String = "", val would: String = "run")

/** "Probar con lo último": what would have happened ([would] `holds`, `held`, `unknown` or `none`), in words, and each step. */
@Serializable
data class TryLast(val would: String = "none", val said: String = "", val steps: List<TryLastStep> = emptyList())

/**
 * One row of the plan card: where it is ([phase] `steps`, `fallback` or `model`, and [index]), its [kind] (`call`, `check`,
 * `wait`, `model`), who does it ([by] `fixed` or `model`), its line from the tool's own description, and the values the
 * person can change in place. A check says what it expects.
 */
@Serializable
data class PlanRow(
  val phase: String,
  val index: Int = 0,
  val kind: String,
  val by: String = "fixed",
  val describe: String = "",
  val values: List<PlanValue> = emptyList(),
  val expect: PlanExpect? = null,
  /** The step's own "solo si", in words. */
  @SerialName("only_if") val onlyIf: OnlyIfSaid? = null,
) {
  val byModel: Boolean get() = by == "model"
}

/** A value of a row: where it lives in the routine's JSON ([path], under the row's step), its [unit] (`seconds`, `minutes`, `number`, `entity`), and what it is now. */
@Serializable
data class PlanValue(val path: List<String>, val unit: String, val value: JsonElement = JsonNull, val label: String? = null)

@Serializable
data class PlanExpect(val pointer: String? = null, val op: String? = null, val value: JsonElement = JsonNull)

/** The last run of a routine's steps: when it started, how it ended (`done`, `failed`, `interrupted`, `running`), and the first step that failed. */
@Serializable
data class LastRun(val id: String? = null, val at: String? = null, val state: String? = null, val failed: String? = null)

/** One step of a run, as `GET /routines/{agent}/{id}/runs` gives it. */
@Serializable
data class StepRecord(
  val phase: String = "steps",
  val index: Int = 0,
  val kind: String = "call",
  val line: String = "",
  val status: String = "pending",
  val tries: Int = 0,
  val polls: Int = 0,
  val error: String? = null,
)

/** One run of a routine's steps: when, how it ended, and each step. */
@Serializable
data class StepRun(
  val id: String,
  val started: String = "",
  val ended: String? = null,
  val state: String = "running",
  val steps: List<StepRecord> = emptyList(),
)

@Serializable
private data class StepRuns(val runs: List<StepRun> = emptyList())

@Serializable
private data class Tried(val run: StepRun? = null)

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
  suspend fun list(agent: String): List<Routine>? = get("/agents/$agent/routines?lang=${java.util.Locale.getDefault().language}")?.let { runCatching { json.decodeFromString<List<Routine>>(it) }.getOrNull() }

  suspend fun create(agent: String, body: String): RoutineResult = saved(connection.request("POST", "/agents/$agent/routines", body))

  suspend fun update(agent: String, id: String, body: String): RoutineResult = saved(connection.request("POST", "/agents/$agent/routines/$id", body))

  suspend fun delete(agent: String, id: String): Boolean = connection.request("DELETE", "/agents/$agent/routines/$id")?.code in 200..299

  /** The runs of its steps, newest first; null when the server cannot be reached. */
  suspend fun runs(agent: String, id: String): List<StepRun>? = get(runsPath(agent, id, java.util.Locale.getDefault().language))?.let { runCatching { json.decodeFromString<StepRuns>(it).runs }.getOrNull() }

  /** "Probar ahora": runs it for real through the gate and answers the run as it stands when the server stops waiting. */
  suspend fun tryNow(agent: String, id: String): StepRun? =
    connection.request("POST", "/routines/$agent/$id/try", "{}")?.takeIf { it.code in 200..299 }?.let { runCatching { json.decodeFromString<Tried>(it.body).run }.getOrNull() }

  /** "Probar con lo último": its checks against the last real thing that started it; nothing runs. Null when not reached. */
  suspend fun tryLast(agent: String, id: String): TryLast? =
    connection.request("POST", "/routines/$agent/$id/try-last?lang=${lang()}", "{}")?.takeIf { it.code in 200..299 }?.let { runCatching { json.decodeFromString<TryLast>(it.body) }.getOrNull() }

  /** "Ideas de rutinas": every template with whether it works now; null when the server cannot be reached. */
  suspend fun ideas(): RoutineIdeas? = get("/routines/ideas?lang=${lang()}")?.let { runCatching { json.decodeFromString<RoutineIdeas>(it) }.getOrNull() }

  /** A routine filled from a template, kept as a paused draft. [body] is `{"template", "values"}`. */
  suspend fun fromTemplate(body: String): RoutineResult = saved(connection.request("POST", "/routines/from-template?lang=${lang()}", body))

  /** The person takes the newer version of the template the routine was made from; nothing else applies it. */
  suspend fun takeTemplate(agent: String, id: String): RoutineResult = saved(connection.request("POST", "/agents/$agent/routines/$id/template?lang=${lang()}", "{}"))

  private fun lang(): String = java.util.Locale.getDefault().language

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

    /** Where a routine's runs are read, in the phone's [language]: the server says each step again in it (wake/plan.worded). */
    fun runsPath(agent: String, id: String, language: String): String = "/routines/$agent/$id/runs?lang=$language"
  }
}
