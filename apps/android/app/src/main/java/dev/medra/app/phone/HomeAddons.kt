package dev.medra.app.phone

import android.content.Context
import dev.medra.app.settings.HomeSettings
import dev.medra.app.ui.home.GenericPieces
import dev.medra.app.ui.home.HomeItem
import dev.medra.app.ui.home.HomeLayout
import dev.medra.app.ui.home.allItems
import dev.medra.app.widgets.MedraWidgetHost
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.util.UUID

/**
 * Everything that can go on the home is an add-on, and the phone keeps one registry of them. An agent asks what exists
 * (`home_find`), then puts one on (`home_place`), moves it (`home_move`) or takes it off (`home_remove`), never knowing each
 * kind: a new add-on is a new [HomePlacer] in [HomeAddons.placers], with no new tool and no change on the server
 * (docs/plans/open-home.md, "Add-ons").
 */
enum class AddonKind(val wire: String) {
  Find("home_find"),
  Place("home_place"),
  Move("home_move"),
  Remove("home_remove");

  companion object {
    fun of(wire: String): AddonKind? = entries.firstOrNull { it.wire == wire }
  }
}

/** What an agent is told of one add-on: its id, what it is, what it takes, and the choices it has now when it has some. */
data class AddonInfo(val id: String, val name: String, val takes: String, val options: List<String> = emptyList())

/** One way of putting something on the home. [place] answers with what really happened, never with what was asked. */
interface HomePlacer {
  val id: String

  /** Whether placing it with [params] may ask the person something on screen (Android's permission, a widget's own settings, a photo to pick). */
  fun needsFront(params: JsonObject): Boolean = false

  suspend fun describe(context: Context): AddonInfo

  suspend fun place(context: Context, params: JsonObject): PhoneResult
}

private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()

/** A generic piece that needs no file: a clock, a note, a counter. */
class PiecePlacer(private val kind: String, private val name: String, private val takes: String) : HomePlacer {
  override val id: String = "piece:$kind"

  override suspend fun describe(context: Context) = AddonInfo(id, name, takes)

  override suspend fun place(context: Context, params: JsonObject): PhoneResult {
    val key = UUID.randomUUID().toString().take(8)
    var result = PhoneResult(false, PhoneResult.FAILED, error = "no home")
    val after = HomeActions.edit(context) { l -> l.applyHomeAction(HomeKind.Add, kind, params.text("name"), key).also { result = it.second }.first }
    return confirmed(after, result, key)
  }
}

/**
 * Something that can ask the person for photos of their own with the system's photo picker, which needs no permission:
 * the home's screen, while it is on screen. Null answer: nobody can ask now.
 */
object PhotoRequests {
  @Volatile private var handler: (suspend (Int) -> List<android.net.Uri>?)? = null

  fun attach(h: suspend (Int) -> List<android.net.Uri>?) { handler = h }
  fun detach(h: suspend (Int) -> List<android.net.Uri>?) { if (handler === h) handler = null }

  /** The photos the person chose (at most [max]), empty when they chose none, null when no screen can ask. */
  suspend fun pick(max: Int): List<android.net.Uri>? = handler?.invoke(max)
}

/** A picture: from an https address, or from photos of the person's own that they pick on the phone. Kept on the phone. */
object ImagePlacer : HomePlacer {
  override val id = "image"

  override fun needsFront(params: JsonObject) = params.text("source") == "pick"

  override suspend fun describe(context: Context) = AddonInfo(
    id, "Picture",
    "either url (the https address of the image itself, such as one the image search found) or source=pick (the person chooses photos of their own on the phone; count says how many, at most 10); name (optional): a short name, to find it later",
  )

  override suspend fun place(context: Context, params: JsonObject): PhoneResult {
    val name = params.text("name")
    if (params.text("source") == "pick") return placePicked(context, name, params.text("count").toIntOrNull() ?: 1)
    val file = AgentPictures.fetch(context.applicationContext, params.text("url"))
      ?: return PhoneResult(false, PhoneResult.FAILED, error = "the picture could not be downloaded from that address")
    return put(context, file, name)
  }

  private suspend fun placePicked(context: Context, name: String, count: Int): PhoneResult {
    val limit = HomeSettings().agentImage.maxPicks
    val chosen = PhotoRequests.pick(count.coerceIn(1, limit)) ?: return PhoneResult(false, PhoneResult.FAILED, error = "Medra's home is not on screen")
    if (chosen.isEmpty()) return PhoneResult(false, "cancelled")
    var placed = 0
    var last: PhoneResult = PhoneResult(false, PhoneResult.FAILED, error = "no picture could be read")
    chosen.forEachIndexed { i, uri ->
      val file = GenericPieces.keep(context.applicationContext, uri) ?: return@forEachIndexed
      // A name is shared out as "name", "name 2"...: each stays findable by its own.
      val told = put(context, file, if (name.isEmpty() || chosen.size == 1) name else if (i == 0) name else "$name ${i + 1}")
      if (told.done) placed++ else last = told
    }
    return if (placed > 0) PhoneResult(true, result = JsonObject(mapOf("placed" to JsonPrimitive(placed), "chosen" to JsonPrimitive(chosen.size)))) else last
  }

  private suspend fun put(context: Context, file: String, name: String): PhoneResult {
    val key = UUID.randomUUID().toString().take(8)
    var result = PhoneResult(false, PhoneResult.FAILED, error = "no home")
    val after = HomeActions.edit(context) { l -> l.applyHomeAction(HomeKind.AddImage, null, name, key, file = file).also { result = it.second }.first }
    val told = confirmed(after, result, key)
    if (!told.done) AgentPictures.drop(context.applicationContext, file)
    return told
  }
}

/** Another app's widget, which Android may ask the person to allow. */
object WidgetAddon : HomePlacer {
  override val id = "widget"
  override fun needsFront(params: JsonObject) = true

  override suspend fun describe(context: Context) = AddonInfo(
    id, "Widget of another app", "app (required): the app's name; widget (optional): the widget's name, when the app offers more than one",
    WidgetActions.offered(context).map { "${it.app}: ${it.widget} (${it.columns}x${it.rows})" },
  )

  override suspend fun place(context: Context, params: JsonObject) = WidgetActions.place(context, params.text("app"), params.text("widget").ifEmpty { null })
}

/** A placed piece is told as there only when the layout read back has it. */
internal fun confirmed(after: HomeLayout?, said: PhoneResult, key: String): PhoneResult = when {
  after == null -> PhoneResult(false, PhoneResult.FAILED, error = "no home")
  said.done && after.allItems().none { it is HomeItem.Generic && it.key == key } -> PhoneResult(false, PhoneResult.FAILED, error = "not on the home")
  else -> said
}

object HomeAddons {
  val placers: List<HomePlacer> = listOf(
    PiecePlacer(GenericPieces.CLOCK, "Clock", "nothing"),
    PiecePlacer(GenericPieces.TEXT, "Note", "name (required): the words"),
    PiecePlacer(GenericPieces.COUNTER, "Counter", "name (optional): shown over the number"),
    ImagePlacer,
    WidgetAddon,
  )

  fun find(id: String): HomePlacer? = placers.firstOrNull { it.id == id }

  /** Whether the call needs Medra in front: only placing an add-on that may ask the person something. */
  fun needsFront(kind: String, p: JsonObject): Boolean {
    if (AddonKind.of(kind) != AddonKind.Place) return false
    return find(p.text("addon"))?.needsFront(p["params"] as? JsonObject ?: JsonObject(emptyMap())) == true
  }

  suspend fun perform(context: Context, action: PhoneAction): PhoneResult {
    val kind = AddonKind.of(action.kind) ?: return PhoneResult(false, PhoneResult.FAILED, error = "unknown action ${action.kind}")
    val p = action.params
    return when (kind) {
      AddonKind.Find -> find(context, p.text("query"))
      AddonKind.Place -> {
        val placer = find(p.text("addon")) ?: return PhoneResult(false, PhoneResult.NO_MATCH, name = p.text("addon"), candidates = placers.map { it.id })
        placer.place(context, p["params"] as? JsonObject ?: JsonObject(emptyMap()))
      }
      AddonKind.Move -> change(context, HomeKind.Move, p)
      AddonKind.Remove -> change(context, HomeKind.Remove, p)
    }
  }

  /** What can go on the home, and what is on it now by a name that can be moved or taken off. */
  /** How an app's widget on the home is named for an agent: "App: Widget", read from the system; null when it cannot be read. */
  private fun widgetNames(context: Context): (HomeItem.Widget) -> String? {
    val pm = context.packageManager
    val manager = MedraWidgetHost.manager(context)
    return { w ->
      runCatching {
        val info = manager.getAppWidgetInfo(w.widgetId) ?: return@runCatching null
        val app = pm.getApplicationLabel(pm.getApplicationInfo(info.provider.packageName, 0)).toString()
        "$app: ${info.loadLabel(pm)}"
      }.getOrNull()
    }
  }

  private suspend fun find(context: Context, query: String): PhoneResult {
    val words = query.lowercase()
    val infos = placers.map { it.describe(context) }.filter { words.isEmpty() || (it.id + " " + it.name + " " + it.options.joinToString(" ")).lowercase().contains(words) }
    val named = HomeActions.current(context)?.let { l -> namedOnHome(l, widgetNames(context)).map { it.second } }.orEmpty()
    return PhoneResult(true, result = JsonObject(mapOf(
      "addons" to JsonArray(infos.map { i ->
        JsonObject(mapOf("id" to JsonPrimitive(i.id), "name" to JsonPrimitive(i.name), "takes" to JsonPrimitive(i.takes), "options" to JsonArray(i.options.map { JsonPrimitive(it) })))
      }),
      "onHome" to JsonArray(named.map { JsonPrimitive(it) }),
    )))
  }

  private suspend fun change(context: Context, kind: HomeKind, p: JsonObject): PhoneResult {
    var result = PhoneResult(false, PhoneResult.FAILED, error = "no home")
    val names = widgetNames(context)
    val after = HomeActions.edit(context) { l ->
      l.applyHomeAction(kind, null, p.text("name"), "", (p["page"] as? JsonPrimitive)?.intOrNull, (p["row"] as? JsonPrimitive)?.intOrNull, (p["col"] as? JsonPrimitive)?.intOrNull, widgetName = names).also { result = it.second }.first
    }
    return if (after == null) PhoneResult(false, PhoneResult.FAILED, error = "no home") else result
  }
}
