package dev.medra.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.booleanOrNull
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
  /** A run of it waits for the person's answer to a question it asked (a permission, a question card, a plan). */
  val waiting: Boolean = false,
  /**
   * The conversation it is busy in, as the server says: where it waits for the person, else where it works now. Null at
   * rest, or from a server that does not say.
   */
  val at: String? = null,
  /** Its last run ended in an error, and none has ended well since. */
  val failed: Boolean = false,
  /** The last thing it said, as one line. */
  val said: String? = null,
  /** How many days the server's default term lasts, for the choice that starts a term again. Null when a hire never ends by default. */
  val defaultDays: Int? = null,
  /** What an offer says of itself. Null for the agents that are already the person's. */
  val offer: Offer? = null,
  /** The person muted its notifications: what it sends is held on the server and logged. */
  val muted: Boolean = false,
  /** Its level in each of the person's apps (services/src/medra/apps/reach.py). Null for an agent that is not the person's. */
  val access: AppAccess? = null,
  /** The skills it has, given one by one and for every other one. Null for an agent that is not the person's, or an older server. */
  val skills: Given? = null,
  /** The connections it may use, the same way. */
  val connections: Given? = null,
) {
  /** What it can use of [kind], in the one shape every kind has. */
  fun given(kind: UseKind): Given? =
    when (kind) {
      UseKind.Apps -> access?.let { a -> Given(a.levels.mapValues { it.value.wire }, a.others.wire) }
      UseKind.Skills -> skills
      UseKind.Connections -> connections
    }

  fun with(kind: UseKind, given: Given): Agent =
    when (kind) {
      UseKind.Apps -> copy(access = AppAccess(given.levels.mapNotNull { (k, v) -> AppLevel.of(v)?.let { k to it } }.toMap(), AppLevel.of(given.others) ?: AppLevel.None))
      UseKind.Skills -> copy(skills = given)
      UseKind.Connections -> copy(connections = given)
    }
}

/**
 * The kinds of thing an agent is given one by one, with a choice for every other one (services/src/medra/harness/manifest.py,
 * `given`): the person's apps, with three levels, and skills and connections, which it has or not. Each kind says its levels
 * in order, where the server takes a change ([path]) and how it is sent and answered, so one component and one client serve
 * them all.
 */
enum class UseKind(val path: String, val levels: List<String>, private val keyField: String, private val reply: String) {
  Apps("apps", listOf("none", "read", "change"), "app", "access"),
  Skills("skills", listOf("off", "on"), "name", "skills"),
  Connections("connections", listOf("off", "on"), "name", "connections");

  /** A level as the server takes it: a word for an app, true or false for the rest. */
  private fun wire(level: String?): JsonPrimitive? =
    when {
      level == null -> null
      this == Apps -> JsonPrimitive(level)
      else -> JsonPrimitive(level == "on")
    }

  /** The body that sets the level of [key], or takes it away with a null [level]; with a null [key], the level of every other one. */
  fun body(key: String?, level: String?): String =
    JsonObject(
      if (key == null) mapOf("others" to (wire(level) ?: JsonNull))
      else mapOf(keyField to JsonPrimitive(key), (if (this == Apps) "level" else "on") to (wire(level) ?: JsonNull)),
    ).toString()

  /** What the server read back after a change, from its answer. */
  fun answer(text: String): Given? = runCatching { Given.of(Json.parseToJsonElement(text).jsonObject[reply]) }.getOrNull()

  /** Whether it has levels (apps), with a level for every other one; the rest an agent has or not, as a list of what it has. */
  val levelled: Boolean get() = this == Apps

  /** The level an exception added for this kind starts at: the next one after the level of every other one, so it differs. */
  fun added(others: String): String = levels[(levels.indexOf(others) + 1).mod(levels.size)]
}

/** What an agent can use of one kind: the person's level for each one they set ([levels], by key), and [others] for the rest. */
data class Given(val levels: Map<String, String> = emptyMap(), val others: String) {
  fun level(key: String): String = levels[key] ?: others

  /** Whether the agent has [key] of a kind it has or not: given, or not taken away while it has every other one. */
  fun has(key: String): Boolean = level(key) == "on"

  companion object {
    /** `{levels: {key: level}, others}` as the server sends every kind; null for anything else. */
    fun of(element: kotlinx.serialization.json.JsonElement?): Given? {
      val o = element as? JsonObject ?: return null
      val others = (o["others"] as? JsonPrimitive)?.contentOrNull ?: return null
      val levels = (o["levels"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
      return Given(levels, others)
    }
  }
}

/** What an agent may do in one app without asking: nothing (it does not see the app), read, or read and change. */
enum class AppLevel(val wire: String) {
  None("none"),
  Read("read"),
  Change("change");

  companion object {
    fun of(wire: String?): AppLevel? = entries.firstOrNull { it.wire == wire }
  }
}

/** An agent's level in each app: the ones the person set, and [others] for every other app, apps made later included. */
data class AppAccess(val levels: Map<String, AppLevel> = emptyMap(), val others: AppLevel = AppLevel.None) {
  fun level(app: String): AppLevel = levels[app] ?: others
}

/** What an agent reads, where it runs and what it keeps, as its tools say (never more). */
data class Offer(val reads: List<String> = emptyList(), val writes: List<String> = emptyList(), val runs: List<String> = emptyList(), val keeps: String = "stays")

/** What came of a call that changes something. */
enum class Outcome { Done, Conflict, Gone, Unreachable }

/**
 * One phone action an agent has (`GET /agents/{id}/tools`): its [tool], its title in the phone's language, the
 * [permission] a call of it gets now (`allow`, `ask` or `deny`) and whether that is the person's own choice ([chosen]; false while
 * they made none, so the agent's grants and autonomy decide).
 */
data class AgentTool(val tool: String, val title: String, val permission: String, val chosen: Boolean = false)

/** The three answers a phone action can have for an agent, in the order they show: Siempre, Preguntar, Nunca. */
val TOOL_PERMISSIONS: List<String> = listOf("allow", "ask", "deny")

/** Reads and changes the agents the person has. */
class AgentsClient(private val connection: Connection = Connection.shared()) {
  /** Every agent, the person's and the ones that could be hired. Null when the assistant cannot be reached. */
  suspend fun list(): List<Agent>? = call("GET", "/agents?lang=${language()}")?.takeIf { it.first == 200 }?.let { runCatching { agents(it.second) }.getOrNull() }

  /** One agent, for the header of its conversation. Null when it is not the person's any more or the assistant cannot be reached. */
  suspend fun get(id: String): Agent? = call("GET", "/agents/$id?lang=${language()}")?.takeIf { it.first == 200 }?.let { runCatching { agent(it.second) }.getOrNull() }

  /**
   * Hires [template] with the server's default term, or for [days] when given, with its level in each app in [apps] and
   * in every other app ([others]; the server's default for a hire when null).
   */
  suspend fun hire(template: String, days: Int? = null, apps: Map<String, AppLevel> = emptyMap(), others: AppLevel? = null): Outcome =
    outcome(call("POST", "/agents/hire", hireBody(template, days, apps, others)))

  /**
   * Sets what the agent can use of [kind]: the level of [key] (null takes it away, so it follows the rest), or with a null
   * [key] the level of every other one. What the server read back, or null when it was not done.
   */
  suspend fun setUse(id: String, kind: UseKind, key: String?, level: String?): Given? =
    call("POST", "/agents/$id/${kind.path}", kind.body(key, level))?.takeIf { it.first == 200 }?.let { kind.answer(it.second) }

  /** Changes the term and the autonomy in place. [days] counts from today and null means no end; [changeTerm] false leaves the term alone. */
  suspend fun terms(id: String, autonomy: String? = null, days: Int? = null, changeTerm: Boolean = false): Outcome =
    outcome(call("POST", "/agents/$id/terms", termsBody(autonomy, days, changeTerm)))

  /** Sets the agent's level in one app. The levels as the server read them back, or null when it was not done. */
  suspend fun setLevel(id: String, app: String, level: AppLevel): AppAccess? =
    call("POST", "/agents/$id/apps", levelBody(app, level))?.takeIf { it.first == 200 }?.let { runCatching { access(Json.parseToJsonElement(it.second).jsonObject["access"]) }.getOrNull() }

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

  /** The phone actions [id] has, with what each gets now and the person's choice; null when it could not be read. */
  suspend fun tools(id: String): List<AgentTool>? =
    call("GET", "/agents/$id/tools")?.takeIf { it.first == 200 }?.let { runCatching { toolsOf(it.second) }.getOrNull() }

  /**
   * The person's choice for [tool] of [id]: `allow` (Siempre), `ask` (Preguntar), `deny` (Nunca), or null to give it back.
   * The tools as the server read them back, or null when it was not done.
   */
  suspend fun setTool(id: String, tool: String, permission: String?): List<AgentTool>? =
    call("POST", "/agents/$id/tools", toolBody(tool, permission))?.takeIf { it.first == 200 }?.let { runCatching { toolsOf(it.second) }.getOrNull() }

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

    fun levelBody(app: String, level: AppLevel): String = JsonObject(mapOf("app" to JsonPrimitive(app), "level" to JsonPrimitive(level.wire))).toString()

    fun toolBody(tool: String, permission: String?): String =
      JsonObject(mapOf("tool" to JsonPrimitive(tool), "permission" to (permission?.let { JsonPrimitive(it) } ?: JsonNull))).toString()

    /** `{id, tools}` as the server sends it, each title in [lang] when it has one. A row without a tool is left out. */
    fun toolsOf(text: String, lang: String = language()): List<AgentTool> =
      (Json.parseToJsonElement(text).jsonObject["tools"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { row ->
        val o = row as? JsonObject ?: return@mapNotNull null
        val tool = (o["tool"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val titles = o["titles"] as? JsonObject
        val title = (titles?.get(lang) as? JsonPrimitive)?.contentOrNull ?: (o["title"] as? JsonPrimitive)?.contentOrNull ?: tool
        val permission = (o["permission"] as? JsonPrimitive)?.contentOrNull?.takeIf { it in TOOL_PERMISSIONS } ?: "ask"
        AgentTool(tool, title, permission, (o["chosen"] as? JsonPrimitive)?.booleanOrNull == true)
      }

    fun hireBody(template: String, days: Int?, apps: Map<String, AppLevel>, others: AppLevel? = null): String =
      JsonObject(
        buildMap {
          put("template", JsonPrimitive(template))
          days?.let { put("days", JsonPrimitive(it)) }
          if (apps.isNotEmpty()) put("apps", JsonObject(apps.mapValues { JsonPrimitive(it.value.wire) }))
          others?.let { put("others", JsonPrimitive(it.wire)) }
        },
      ).toString()

    /** `{levels: {app: level}, others}` as the server sends it; null for an agent that is not the person's. */
    fun access(element: kotlinx.serialization.json.JsonElement?): AppAccess? {
      val o = element as? JsonObject ?: return null
      val levels = (o["levels"] as? JsonObject).orEmpty().mapNotNull { (app, level) -> AppLevel.of((level as? JsonPrimitive)?.contentOrNull)?.let { app to it } }.toMap()
      return AppAccess(levels, AppLevel.of(o["others"]?.jsonPrimitive?.contentOrNull) ?: AppLevel.None)
    }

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
        waiting = o["waiting"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
        at = o["at"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
        failed = o["failed"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
        said = o["said"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
        defaultDays = o["default_days"]?.jsonPrimitive?.intOrNull,
        offer = (o["offer"] as? JsonObject)?.let { offer(it) },
        muted = o["muted"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
        access = access(o["access"]),
        skills = Given.of(o["skills"]),
        connections = Given.of(o["connections"]),
      )

    private fun offer(o: JsonObject): Offer {
      fun list(key: String) = (o[key] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
      return Offer(list("reads"), list("writes"), list("runs"), o["keeps"]?.jsonPrimitive?.contentOrNull ?: "stays")
    }
  }
}
