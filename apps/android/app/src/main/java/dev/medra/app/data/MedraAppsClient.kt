package dev.medra.app.data

import dev.medra.app.settings.AppsSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** An app an agent made from a template, as `GET /apps` lists it (services/README.md, Apps and widgets). */
data class MedraApp(
  val id: String,
  val name: String,
  /** The template's icon, a Lucide name. */
  val icon: String,
  val template: String,
  val templateName: String,
  val description: String = "",
  val paused: Boolean = false,
  val widget: Boolean = false,
  /** The note an app made before each app had its own store kept its data in. Empty for an app made since. */
  val note: String = "",
  /** The key of the app's own store on the server, where its data is (docs/DECISIONS.md, what a Medra app is). */
  val store: String = "",
  val created: String = "",
  /** `note` for an app that keeps its data in a note, `live` for one that reads it by itself (the weather, a live screen). */
  val templateKind: String = "note",
  /** The template's own icon, a Lucide name; empty from a server that does not send it. */
  val templateIcon: String = "",
  /** The app's own colour, light and dark, as the server paints it; null from a server that does not send it. */
  val hue: AppHue? = null,
  /**
   * A widget with no app of its own (the greeting, the Ask field): the server keeps it as an app, but leaves it out of
   * `GET /apps`, so what the phone keeps of apps by that list never counts it (`AppLocal.tracks`).
   */
  val standalone: Boolean = false,
  /** The person answered something for the app's parts (a host, a tool) that can be forgotten, as the server's list says. */
  val hasGrants: Boolean = false,
) {
  val live: Boolean get() = templateKind == "live"

  /**
   * Which app this is under its id. An id is reused when an app is deleted and another is made with the same name, so the
   * phone tells the two apart by what never changes after an app is made: the day it was made, its template and its note,
   * or for an app made since apps have their own store, that store (each new app gets one of its own). An app whose note
   * was moved into a store keeps its note's name, so it stays the same app on the phone.
   */
  val incarnation: String get() = "$created|$template|${note.ifEmpty { store }}"
}

/**
 * When a live app's screen was made and whether it is due, as `GET /apps/{id}` sends it in `live` (services/README.md,
 * Live apps). [updatedText] is already in the app's language ("Actualizado a las 09:00").
 */
data class LiveInfo(
  /** `weather` (a forecast, no model call) or `agent` (a screen the model makes). */
  val source: String = "agent",
  val everyMinutes: Int = 60,
  val updatedAt: String? = null,
  val updatedText: String? = null,
  val nextAt: String? = null,
  val stale: Boolean = false,
  /** The latest try failed; the program is still the last good one. */
  val failed: Boolean = false,
  val failedAt: String? = null,
  val error: String? = null,
  val toolsUsed: List<String> = emptyList(),
  /**
   * For an app routines fill ([source] `routine`): `current`, `stale` (past its time, drawn dimmed), `hidden` (stale long
   * enough to give way to the waiting line) or `waiting` (nothing written yet). Null for any other live app.
   */
  val state: String? = null,
) {
  /** Whether routines fill this app (docs/plans/agent-filled-apps.md): what it shows is theirs, written at their times. */
  val filled: Boolean get() = source == "routine"
}

/** One app as `GET /apps/{id}` sends it: the row, the screen to draw (OpenUI Lang) and the figures worked out from the note. */
/** An app's own colour in light and in dark, as ARGB (`color` in the server's row, services/src/medra/apps/book.py). */
@kotlinx.serialization.Serializable
data class AppHue(val light: Long, val dark: Long) {
  companion object {
    private fun argb(hex: String?): Long? = hex?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { 0xFF000000 or it }

    /** `{name, light: "#4a9bd1", dark: "#6db3e3"}`, or null when it is not that. */
    fun of(o: JsonObject?): AppHue? {
      if (o == null) return null
      val light = argb((o["light"] as? JsonPrimitive)?.contentOrNull) ?: return null
      return AppHue(light, argb((o["dark"] as? JsonPrimitive)?.contentOrNull) ?: light)
    }
  }
}

data class MedraAppDetail(
  val app: MedraApp,
  val program: String,
  val summary: JsonObject = JsonObject(emptyMap()),
  val entries: Int = 0,
  val ignoredLines: Int = 0,
  /** The widget's screen (OpenUI Lang), when the app has its widget on. */
  val widgetProgram: String? = null,
  /** The widget was written for this app (by the app maker), not taken from its template: Medra's home draws it live. */
  val widgetWritten: Boolean = false,
  /** Only for a live app. */
  val live: LiveInfo? = null,
  /** The app as the backend sent it, for what a free-form part reads (its params, data, words, reminder and grants). */
  val raw: JsonObject = JsonObject(emptyMap()),
) {
  /** The latest conversation with Medra opened from inside the app, taken up again when the face is tapped. */
  val conversation: String? get() = (raw["conversation"] as? JsonPrimitive)?.contentOrNull

  /** The reminder the phone schedules, when the app has one. */
  val reminder: Reminder? get() = Reminder.of(raw["reminder"] as? JsonObject, app.id)

  /**
   * The program of the app's widget [widget] (`main` is its first), as `widgets` in `GET /apps/{id}` has it, when it was
   * written for the app (so Medra's home draws it live). Null for one that is not there or keeps its template's snapshot.
   */
  fun widgetProgramOf(widget: String): String? {
    val row = (raw["widgets"] as? JsonArray)?.firstOrNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull == widget } as? JsonObject
    if (row != null) {
      val written = (row["written"] as? JsonPrimitive)?.booleanOrNull == true
      return (row["program"] as? JsonPrimitive)?.contentOrNull?.takeIf { written && it.isNotBlank() }
    }
    return if (widget == "main") widgetProgram?.takeIf { widgetWritten } else null
  }

  /** What a free-form part of the app's screen reads as its context (docs/SANDBOX.md). */
  fun sandboxContext(): JsonObject = JsonObject(buildMap {
    put("app", JsonObject(mapOf("id" to JsonPrimitive(app.id), "name" to JsonPrimitive(app.name))))
    raw["params"]?.let { put("params", it) }
    (raw["data"] as? JsonObject)?.let { d -> put("data", JsonObject(listOfNotNull(d["summary"]?.let { "summary" to it }, d["entries"]?.let { "entries" to it }).toMap())) }
    raw["words"]?.let { put("words", it) }
    raw["reminder"]?.let { put("reminder", it) }
    raw["color"]?.let { put("color", it) }
    put("grants", raw["grants"] ?: JsonArray(emptyList()))
  })
}

/** When an app reminds the person, as `GET /apps/{id}` sends it in `reminder`: times of the day (HH:MM) on weekdays 1 to 7. */
data class Reminder(val app: String, val on: Boolean, val times: List<String>, val days: List<Int>, val title: String, val text: String, val every: Double? = null, val start: String? = null, val end: String? = null, val at: String? = null) {
  companion object {
    fun of(o: JsonObject?, app: String): Reminder? {
      o ?: return null
      fun t(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
      return Reminder(
        app = app,
        on = (o["on"] as? JsonPrimitive)?.booleanOrNull ?: false,
        times = (o["times"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
        days = (o["days"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toIntOrNull() }.orEmpty().ifEmpty { (1..7).toList() },
        title = t("title").orEmpty(),
        text = t("text").orEmpty(),
        every = t("every")?.toDoubleOrNull(),
        start = t("start"),
        end = t("end"),
        at = t("at"),
      )
    }
  }
}

/** What came of reading one app. */
sealed interface AppRead {
  data class Found(val detail: MedraAppDetail, val raw: String) : AppRead
  /** The server answered that there is no app with this id: it was deleted. */
  data object Gone : AppRead
  /** No answer, or one that could not be read. */
  data object Unreachable : AppRead
}

/** What an app's page reads and changes on the server. [MedraAppsClient] is the one the phone uses. */
interface AppPageSource {
  suspend fun read(id: String): AppRead

  /** The read for drawing the app's widget, which only counts as seen (`?seen=widget`): it never wakes a routine. */
  suspend fun readWidget(id: String): AppRead = read(id)
  suspend fun get(id: String): MedraAppDetail?
  suspend fun refresh(id: String): Pair<RefreshOutcome, String?>

  /** [outside]: the person said to write an app routines fill now, outside every routine's window. */
  suspend fun refresh(id: String, outside: Boolean): Pair<RefreshOutcome, String?> = refresh(id)
  suspend fun entry(call: AppEntryCall): EntryOutcome
  suspend fun tool(id: String, name: String, args: JsonObject): Pair<dev.medra.app.ui.render.sandbox.ToolAnswer, MedraAppDetail?>
  suspend fun grant(id: String, tool: String, permission: String?): MedraAppDetail?
  suspend fun setPaused(id: String, paused: Boolean): Boolean
  suspend fun delete(id: String): Boolean

  /** The app's versions, newest first, or null when they could not be read. */
  suspend fun versions(id: String): List<AppVersion>? = null

  /** Takes the app back to version [n]'s look; its data stays. */
  suspend fun restore(id: String, n: Int): RestoreOutcome = RestoreOutcome.Unreachable

  /** Makes a copy of the app, with its records when [data] says so (the server's own setting when null). */
  suspend fun copy(id: String, data: Boolean?, language: String?): MedraAppDetail? = null

  /** Whether a copy takes the records when nobody says, as the server is set (`app_copy_data`), or null when not known. */
  suspend fun copiesData(): Boolean? = null

  /** The name of each of the person's agents, by id, for saying who made a version. */
  suspend fun agentNames(): Map<String, String> = emptyMap()

  /** The name of the person's app [id], or null when it is not one of theirs or could not be read. */
  suspend fun appName(id: String): String? = null

  /** What the server says of capability [cap] for app [id] (phone/Capabilities.kt), or null when it is not declared or not known. */
  suspend fun capability(id: String, cap: String): dev.medra.app.phone.CapGrant? = null
}

/**
 * One version of an app's look (services/README.md, `GET /apps/{id}/versions`): when, who made it ([by]: maker, person or
 * agent, with the agent's id in [agent]; null for how it was before versions were kept), what changed, and whether it
 * is the one the app shows.
 */
data class AppVersion(val n: Int, val at: String?, val by: String?, val agent: String? = null, val summary: String = "", val current: Boolean = false)

/** What came of going back to a version: the app as it shows now, refused with the server's words, or not reached. */
sealed interface RestoreOutcome {
  data class Restored(val detail: MedraAppDetail) : RestoreOutcome
  data class Refused(val message: String?) : RestoreOutcome
  data object Unreachable : RestoreOutcome
}

/** What came of asking a live app for a new screen now. */
sealed interface RefreshOutcome {
  data class Made(val detail: MedraAppDetail) : RefreshOutcome
  /** Refreshed a moment ago (429): the backend says how many seconds to wait. */
  data class TooSoon(val seconds: Int) : RefreshOutcome
  /**
   * An app routines fill, asked outside every routine's window (409, `outside_window`): writing it now would be about
   * another time (the morning's at night), so the person is asked first; [next] is when it is written next, in its words
   * or as the server gave it.
   */
  data class OutsideWindow(val next: String?) : RefreshOutcome
  /** The backend answered with something else, or what it sent could not be read. */
  data object Failed : RefreshOutcome
  data object Unreachable : RefreshOutcome
}


/**
 * What an agent offers at the end of an answer: an app made from [template] with [params] already checked and complete.
 * Make it is `POST /apps` with them, Not now is `POST /apps/offers/decline`.
 */
data class AppOffer(
  val id: String,
  val title: String,
  val name: String,
  val reads: List<String> = emptyList(),
  val keeps: List<String> = emptyList(),
  val unlocks: List<String> = emptyList(),
  val template: String,
  val params: JsonObject = JsonObject(emptyMap()),
  val why: String = "",
  val language: String? = null,
)

/** A button of an app's screen that logs an entry: the app it names and the values to post, instead of a message to the model. */
data class AppEntryCall(val app: String, val values: JsonObject)

/** What came of logging an entry. */
sealed interface EntryOutcome {
  data class Logged(val detail: MedraAppDetail) : EntryOutcome
  /** The app is paused and refuses entries (409), or the value was not one it takes (400). [message] is the backend's, in English. */
  data class Refused(val paused: Boolean, val message: String? = null) : EntryOutcome
  data object Unreachable : EntryOutcome
}

/** Reads and changes the apps the person has. Every call is null or false when the backend cannot be reached. */
class MedraAppsClient(
  private val connection: Connection = Connection.shared(),
  private val options: AppsSettings = AppsSettings(),
) : AppPageSource {
  suspend fun list(): List<MedraApp>? = call("GET", "/apps")?.takeIf { it.first == 200 }?.let { runCatching { apps(it.second) }.getOrNull() }

  /** The app now. A live screen that is due is made before the backend answers, so this can wait for the model. */
  override suspend fun get(id: String): MedraAppDetail? = getRaw(id)?.first

  /** The app now, or that the server no longer has it (a 404), or that it could not be asked. */
  override suspend fun read(id: String): AppRead =
    request("GET", "/apps/$id", null, options.liveReadTimeoutMillis)?.let(::readOf) ?: AppRead.Unreachable

  /** The same, with the body as it came, for the copy kept on the phone. */
  suspend fun getRaw(id: String): Pair<MedraAppDetail, String>? =
    call("GET", "/apps/$id", readTimeout = options.liveReadTimeoutMillis)?.takeIf { it.first == 200 }?.let { r -> runCatching { detail(r.second) to r.second }.getOrNull() }

  /** A live app's screen made again now, with the body as it came when it was made. */
  /** Its widget drawn on the home: a read that only counts as the app being seen, and never wakes a routine. */
  override suspend fun readWidget(id: String): AppRead =
    request("GET", "/apps/$id?seen=widget", null, options.liveReadTimeoutMillis)?.let(::readOf) ?: AppRead.Unreachable

  override suspend fun refresh(id: String): Pair<RefreshOutcome, String?> = refresh(id, outside = false)

  override suspend fun refresh(id: String, outside: Boolean): Pair<RefreshOutcome, String?> {
    val path = if (outside) "/apps/$id/refresh?outside=true" else "/apps/$id/refresh"
    val reply = request("POST", path, "{}", options.liveReadTimeoutMillis) ?: return RefreshOutcome.Unreachable to null
    val outcome = refreshOutcome(reply, options.refreshWaitSeconds)
    return outcome to reply.body.takeIf { outcome is RefreshOutcome.Made }
  }

  /** Makes the app an offer named. */
  suspend fun make(offer: AppOffer, widget: Boolean = false): MedraAppDetail? =
    call("POST", "/apps", makeBody(offer, widget))?.takeIf { it.first in 200..299 }?.let { runCatching { detail(it.second) }.getOrNull() }

  /** The person said Not now: the backend remembers it and does not offer it again. */
  suspend fun decline(offer: AppOffer): Boolean =
    call("POST", "/apps/offers/decline", JsonObject(mapOf("template" to JsonPrimitive(offer.template), "params" to offer.params)).toString())?.first in 200..299

  override suspend fun entry(call: AppEntryCall): EntryOutcome {
    val response = call("POST", "/apps/${call.app}/entries", JsonObject(mapOf("values" to call.values)).toString()) ?: return EntryOutcome.Unreachable
    if (response.first in 200..299) return runCatching { EntryOutcome.Logged(detail(response.second)) }.getOrElse { EntryOutcome.Refused(false) }
    return EntryOutcome.Refused(paused = response.first == 409, message = errorText(response.second))
  }

  /** Runs a tool for the app's free-form part (POST /apps/{id}/tools/{name}), under the person's grants. */
  override suspend fun tool(id: String, name: String, args: JsonObject): Pair<dev.medra.app.ui.render.sandbox.ToolAnswer, MedraAppDetail?> {
    val reply = request("POST", "/apps/$id/tools/$name", JsonObject(mapOf("args" to args)).toString(), options.readTimeoutMillis)
      ?: return dev.medra.app.ui.render.sandbox.ToolAnswer.Failed("no connection") to null
    return toolAnswer(reply)
  }

  /** Keeps the person's answer for one tool of an app: allow, deny, or null to forget it. */
  override suspend fun grant(id: String, tool: String, permission: String?): MedraAppDetail? =
    call("POST", "/apps/$id/grants", JsonObject(mapOf("tool" to JsonPrimitive(tool), "permission" to (permission?.let { JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull))).toString())
      ?.takeIf { it.first in 200..299 }?.let { runCatching { detail(it.second) }.getOrNull() }

  /** Pauses or resumes the app, or turns its widget on or off. Null leaves that part alone. */
  suspend fun state(id: String, paused: Boolean? = null, widget: Boolean? = null): Boolean =
    call("POST", "/apps/$id/state", JsonObject(buildMap { paused?.let { put("paused", JsonPrimitive(it)) }; widget?.let { put("widget", JsonPrimitive(it)) } }).toString())?.first in 200..299

  override suspend fun setPaused(id: String, paused: Boolean): Boolean = state(id, paused = paused)

  /** Deletes the app and its data (the server keeps a copy aside). Notes stay. */
  override suspend fun delete(id: String): Boolean = call("DELETE", "/apps/$id")?.first.let { it != null && it in 200..299 }

  override suspend fun versions(id: String): List<AppVersion>? =
    call("GET", "/apps/$id/versions")?.takeIf { it.first == 200 }?.let { runCatching { versionsOf(it.second) }.getOrNull() }

  override suspend fun restore(id: String, n: Int): RestoreOutcome {
    val reply = request("POST", "/apps/$id/versions/$n/restore", "{}", options.liveReadTimeoutMillis) ?: return RestoreOutcome.Unreachable
    if (reply.code in 200..299) return runCatching { RestoreOutcome.Restored(detail(reply.body)) }.getOrElse { RestoreOutcome.Refused(null) }
    return RestoreOutcome.Refused(errorText(reply.body))
  }

  override suspend fun copy(id: String, data: Boolean?, language: String?): MedraAppDetail? {
    val body = JsonObject(buildMap { data?.let { put("data", JsonPrimitive(it)) }; language?.let { put("language", JsonPrimitive(it)) } }).toString()
    return call("POST", "/apps/$id/copy", body, options.liveReadTimeoutMillis)?.takeIf { it.first in 200..299 }?.let { runCatching { detail(it.second) }.getOrNull() }
  }

  override suspend fun copiesData(): Boolean? =
    ServerSettingsClient(connection).list()?.settings?.firstOrNull { it.name == "app_copy_data" }?.value?.let { (it as? JsonPrimitive)?.booleanOrNull }

  override suspend fun appName(id: String): String? = list()?.firstOrNull { it.id == id }?.name

  /**
   * The app's row for `cap:<cap>` in `GET /apps/{id}/tools` (the permission the server's one rule gives it now) and the
   * capability's options from `GET /capabilities` (how the person set it). Asked at every call, so a change in Ajustes or
   * a Nunca holds at once.
   */
  override suspend fun capability(id: String, cap: String): dev.medra.app.phone.CapGrant? {
    val rows = call("GET", "/apps/$id/tools")?.takeIf { it.first == 200 }?.let { runCatching { Json.parseToJsonElement(it.second).jsonArray }.getOrNull() } ?: return null
    val row = rows.firstOrNull { (it as? JsonObject)?.text("name") == "cap:$cap" } as? JsonObject ?: return null
    val listed = call("GET", "/capabilities")?.takeIf { it.first == 200 }?.let { runCatching { Json.parseToJsonElement(it.second).jsonObject["capabilities"]?.jsonArray }.getOrNull() }
    val options = listed?.firstOrNull { (it as? JsonObject)?.text("id") == cap }?.let { (it as JsonObject)["options"] as? JsonObject }
    return dev.medra.app.phone.CapGrant(row.text("permission") ?: "deny", row.text("error"), row.text("title").orEmpty(), options ?: JsonObject(emptyMap()))
  }

  override suspend fun agentNames(): Map<String, String> = AgentsClient(connection).list()?.associate { it.id to it.name }.orEmpty()

  private suspend fun call(method: String, path: String, body: String? = null, readTimeout: Int = options.readTimeoutMillis): Pair<Int, String>? =
    request(method, path, body, readTimeout)?.let { it.code to it.body }

  private suspend fun request(method: String, path: String, body: String?, readTimeout: Int): Reply? =
    connection.request(method, path, body, readTimeout, options.connectTimeoutMillis)

  companion object {
    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.texts(key: String): List<String> = (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

    fun apps(text: String): List<MedraApp> = Json.parseToJsonElement(text).jsonArray.mapNotNull { (it as? JsonObject)?.let(::app) }

    fun app(o: JsonObject): MedraApp =
      MedraApp(
        id = o.getValue("id").jsonPrimitive.content,
        name = o.text("name").orEmpty(),
        icon = o.text("icon") ?: "layout-grid",
        template = o.text("template").orEmpty(),
        // The kind as the person reads it; a server from before kind_name sends only the template's name.
        templateName = o.text("kind_name") ?: o.text("template_name") ?: o.text("template").orEmpty(),
        description = o.text("description").orEmpty(),
        paused = o.text("state") == "paused",
        widget = (o["widget"] as? JsonPrimitive)?.booleanOrNull ?: false,
        note = o.text("note").orEmpty(),
        store = o.text("store").orEmpty(),
        created = o.text("created").orEmpty(),
        templateKind = o.text("template_kind") ?: "note",
        templateIcon = o.text("template_icon").orEmpty(),
        hue = AppHue.of(o["color"] as? JsonObject),
        standalone = o.flag("standalone"),
        hasGrants = o.flag("has_grants"),
      )

    private fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: false

    /** The `live` block of a live app, or null when there is none (a note app). */
    fun liveInfo(o: JsonObject?): LiveInfo? {
      o ?: return null
      return LiveInfo(
        source = o.text("source") ?: "agent",
        everyMinutes = o.text("every_minutes")?.toDoubleOrNull()?.toInt() ?: 60,
        updatedAt = o.text("updated_at"),
        updatedText = o.text("updated_text")?.takeIf { it.isNotBlank() },
        nextAt = o.text("next_at"),
        stale = o.flag("stale"),
        failed = o.flag("failed"),
        failedAt = o.text("failed_at"),
        error = o.text("error"),
        toolsUsed = o.texts("tools_used"),
        state = o.text("state"),
      )
    }

    /** What a read's answer means: the app, gone (a 404 for the app, not for apps being off on the server), or nothing usable. */
    fun readOf(reply: Reply): AppRead = when {
      reply.code == 200 -> runCatching { AppRead.Found(detail(reply.body), reply.body) }.getOrElse { AppRead.Unreachable }
      reply.code == 404 && errorText(reply.body) != APPS_OFF -> AppRead.Gone
      else -> AppRead.Unreachable
    }

    /** What the server says when apps are turned off there, which is a 404 too but says nothing about one app. */
    private const val APPS_OFF = "apps are turned off"

    /** What a refresh's answer means. A 429 with no usable `Retry-After` waits [fallbackWait] seconds. */
    fun refreshOutcome(reply: Reply, fallbackWait: Int = 30): RefreshOutcome = when {
      reply.code in 200..299 -> runCatching { RefreshOutcome.Made(detail(reply.body)) }.getOrElse { RefreshOutcome.Failed }
      reply.code == 429 -> RefreshOutcome.TooSoon((reply.retryAfter ?: fallbackWait).coerceAtLeast(1))
      reply.code == 409 -> outsideWindow(reply.body) ?: RefreshOutcome.Failed
      else -> RefreshOutcome.Failed
    }

    /** A 409 that says the refresh is outside every routine's window, with when it is written next. */
    private fun outsideWindow(body: String): RefreshOutcome.OutsideWindow? = runCatching {
      val detail = Json.parseToJsonElement(body).jsonObject["detail"] as? JsonObject ?: return null
      if (detail.text("reason") != "outside_window") return null
      val next = detail["next"]
      RefreshOutcome.OutsideWindow((next as? JsonObject)?.let { it.text("said") ?: it.text("at") } ?: (next as? JsonPrimitive)?.contentOrNull)
    }.getOrNull()

    fun detail(text: String): MedraAppDetail {
      val o = Json.parseToJsonElement(text).jsonObject
      val data = o["data"] as? JsonObject
      return MedraAppDetail(
        app = app(o),
        program = o.text("program").orEmpty(),
        widgetProgram = o.text("widget_program")?.takeIf { it.isNotBlank() },
        widgetWritten = (o["widget_written"] as? JsonPrimitive)?.booleanOrNull == true,
        summary = data?.get("summary") as? JsonObject ?: JsonObject(emptyMap()),
        entries = (data?.get("entries") as? JsonArray)?.size ?: 0,
        ignoredLines = (data?.get("ignored_lines") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0,
        live = liveInfo(o["live"] as? JsonObject),
        raw = o,
      )
    }

    /** What a tool call of an app's part came to, from the backend's answer. */
    fun toolAnswer(reply: Reply): Pair<dev.medra.app.ui.render.sandbox.ToolAnswer, MedraAppDetail?> {
      val body = runCatching { Json.parseToJsonElement(reply.body).jsonObject }.getOrNull()
      if (reply.code in 200..299 && body != null) {
        val app = (body["app"] as? JsonObject)?.let { runCatching { detail(it.toString()) }.getOrNull() }
        val result = (body["result"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        return dev.medra.app.ui.render.sandbox.ToolAnswer.Done(result, app?.sandboxContext()) to app
      }
      val detail = body?.get("detail") as? JsonObject
      val permission = (detail?.get("permission") as? JsonPrimitive)?.contentOrNull
      fun t(k: String) = (detail?.get(k) as? JsonPrimitive)?.contentOrNull
      return when {
        reply.code == 403 && permission == "ask" -> dev.medra.app.ui.render.sandbox.ToolAnswer.Ask(t("tool").orEmpty(), t("title") ?: t("tool").orEmpty(), t("effect") ?: "external", t("detail"), t("asks")?.takeIf { it.isNotBlank() }) to null
        reply.code == 403 -> dev.medra.app.ui.render.sandbox.ToolAnswer.Denied to null
        else -> dev.medra.app.ui.render.sandbox.ToolAnswer.Failed(errorText(reply.body) ?: "the tool failed") to null
      }
    }

    /** The versions' list as the server gives it, newest first. */
    fun versionsOf(text: String): List<AppVersion> =
      (Json.parseToJsonElement(text).jsonObject["versions"] as? JsonArray).orEmpty().mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val n = (o["n"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: return@mapNotNull null
        val by = o["by"] as? JsonObject
        AppVersion(
          n = n,
          at = o.text("at"),
          by = by?.text("kind"),
          agent = by?.text("id"),
          summary = o.text("summary").orEmpty(),
          current = o.flag("current"),
        )
      }

    /** The offer event's JSON (the `text` of `{"type": "offer"}`). Null when it is not an app offer this client can make. */
    fun offer(text: String): AppOffer? =
      runCatching {
        val o = Json.parseToJsonElement(text).jsonObject
        if ((o.text("kind") ?: "app") != "app") return null
        val template = o.text("template")?.takeIf { it.isNotBlank() } ?: return null
        AppOffer(
          id = o.text("id") ?: "offer-$template",
          title = o.text("title") ?: o.text("name").orEmpty(),
          name = o.text("name") ?: o.text("title").orEmpty(),
          reads = o.texts("reads"),
          keeps = o.texts("keeps"),
          unlocks = o.texts("unlocks"),
          template = template,
          params = o["params"] as? JsonObject ?: JsonObject(emptyMap()),
          why = o.text("why").orEmpty(),
          language = o.text("language"),
        )
      }.getOrNull()

    fun makeBody(offer: AppOffer, widget: Boolean): String =
      JsonObject(
        buildMap {
          put("template", JsonPrimitive(offer.template))
          put("params", offer.params)
          put("widget", JsonPrimitive(widget))
          offer.language?.let { put("language", JsonPrimitive(it)) }
        },
      ).toString()

    /** FastAPI says what went wrong as `{"detail": "..."}`. */
    fun errorText(body: String): String? = runCatching { (Json.parseToJsonElement(body).jsonObject["detail"] as? JsonPrimitive)?.contentOrNull }.getOrNull()

    /**
     * The entry a screen's button carries in its context, `{app: "<id>", entry: {...}}`, or null for a context that names
     * no app, which goes to the model as before.
     */
    fun route(context: JsonElement?): AppEntryCall? {
      val o = context as? JsonObject ?: return null
      val app = (o["app"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
      val entry = o["entry"] as? JsonObject ?: return null
      return AppEntryCall(app, entry)
    }
  }
}
