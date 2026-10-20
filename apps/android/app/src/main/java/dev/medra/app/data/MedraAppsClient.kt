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
)

/** One app as `GET /apps/{id}` sends it: the row, the screen to draw (OpenUI Lang) and the figures worked out from the note. */
data class MedraAppDetail(
  val app: MedraApp,
  val program: String,
  val summary: JsonObject = JsonObject(emptyMap()),
  val entries: Int = 0,
  val ignoredLines: Int = 0,
  /** The widget's screen (OpenUI Lang), when the app has its widget on. */
  val widgetProgram: String? = null,
  /** Only for a live app. */
  val live: LiveInfo? = null,
  /** The app as the backend sent it, for what a free-form part reads (its params, data, words, reminder and grants). */
  val raw: JsonObject = JsonObject(emptyMap()),
) {
  /** Whether agents may read or write this app's data: `allow`, `ask` (each time) or `deny` (never). */
  val agentAccess: String get() = (raw["agent_access"] as? JsonPrimitive)?.contentOrNull ?: "ask"

  /** Whether the app has its own agent ("Ask this app"), and its latest conversation. */
  val agentOn: Boolean get() = ((raw["agent"] as? JsonObject)?.get("on") as? JsonPrimitive)?.booleanOrNull ?: false
  val agentConversation: String? get() = ((raw["agent"] as? JsonObject)?.get("conversation") as? JsonPrimitive)?.contentOrNull

  /** The reminder the phone schedules, when the app has one. */
  val reminder: Reminder? get() = Reminder.of(raw["reminder"] as? JsonObject, app.id)

  /** What a free-form part of the app's screen reads as its context (docs/SANDBOX.md). */
  fun sandboxContext(): JsonObject = JsonObject(buildMap {
    put("app", JsonObject(mapOf("id" to JsonPrimitive(app.id), "name" to JsonPrimitive(app.name))))
    raw["params"]?.let { put("params", it) }
    (raw["data"] as? JsonObject)?.let { d -> put("data", JsonObject(listOfNotNull(d["summary"]?.let { "summary" to it }, d["entries"]?.let { "entries" to it }).toMap())) }
    raw["words"]?.let { put("words", it) }
    raw["reminder"]?.let { put("reminder", it) }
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
  suspend fun get(id: String): MedraAppDetail?
  suspend fun refresh(id: String): Pair<RefreshOutcome, String?>
  suspend fun entry(call: AppEntryCall): EntryOutcome
  suspend fun tool(id: String, name: String, args: JsonObject): Pair<dev.medra.app.ui.render.sandbox.ToolAnswer, MedraAppDetail?>
  suspend fun grant(id: String, tool: String, permission: String?): MedraAppDetail?
  suspend fun setPaused(id: String, paused: Boolean): Boolean
  suspend fun delete(id: String): Boolean
  /** Whether agents may use the app's data: allow, ask or deny. The app as it is after, or null when it was not saved. */
  suspend fun access(id: String, permission: String): MedraAppDetail? = null
  /** Turns the app's own agent on or off. */
  suspend fun setAgent(id: String, on: Boolean): Boolean = false
}

/** What came of asking a live app for a new screen now. */
sealed interface RefreshOutcome {
  data class Made(val detail: MedraAppDetail) : RefreshOutcome
  /** Refreshed a moment ago (429): the backend says how many seconds to wait. */
  data class TooSoon(val seconds: Int) : RefreshOutcome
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
  override suspend fun refresh(id: String): Pair<RefreshOutcome, String?> {
    val reply = request("POST", "/apps/$id/refresh", "{}", options.liveReadTimeoutMillis) ?: return RefreshOutcome.Unreachable to null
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

  override suspend fun access(id: String, permission: String): MedraAppDetail? =
    call("POST", "/apps/$id/access", JsonObject(mapOf("permission" to JsonPrimitive(permission))).toString())
      ?.takeIf { it.first in 200..299 }?.let { runCatching { detail(it.second) }.getOrNull() }
      // The server reads the app back; the phone checks the answer is the one it sent before it says it is done.
      ?.takeIf { it.agentAccess == permission }

  override suspend fun setAgent(id: String, on: Boolean): Boolean =
    call("POST", "/apps/$id/state", JsonObject(mapOf("agent" to JsonPrimitive(on))).toString())
      ?.takeIf { it.first in 200..299 }?.let { runCatching { detail(it.second).agentOn == on }.getOrNull() } ?: false

  /** Deletes the app and its data (the server keeps a copy aside). Notes stay. */
  override suspend fun delete(id: String): Boolean = call("DELETE", "/apps/$id")?.first.let { it != null && it in 200..299 }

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
        templateName = o.text("template_name") ?: o.text("template").orEmpty(),
        description = o.text("description").orEmpty(),
        paused = o.text("state") == "paused",
        widget = (o["widget"] as? JsonPrimitive)?.booleanOrNull ?: false,
        note = o.text("note").orEmpty(),
        store = o.text("store").orEmpty(),
        created = o.text("created").orEmpty(),
        templateKind = o.text("template_kind") ?: "note",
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
      else -> RefreshOutcome.Failed
    }

    fun detail(text: String): MedraAppDetail {
      val o = Json.parseToJsonElement(text).jsonObject
      val data = o["data"] as? JsonObject
      return MedraAppDetail(
        app = app(o),
        program = o.text("program").orEmpty(),
        widgetProgram = o.text("widget_program")?.takeIf { it.isNotBlank() },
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
        reply.code == 403 && permission == "ask" -> dev.medra.app.ui.render.sandbox.ToolAnswer.Ask(t("tool").orEmpty(), t("title") ?: t("tool").orEmpty(), t("effect") ?: "external", t("detail")) to null
        reply.code == 403 -> dev.medra.app.ui.render.sandbox.ToolAnswer.Denied to null
        else -> dev.medra.app.ui.render.sandbox.ToolAnswer.Failed(errorText(reply.body) ?: "the tool failed") to null
      }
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
