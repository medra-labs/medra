package dev.medra.app.phone

import android.content.Context
import dev.medra.app.ui.home.GenericPieces
import dev.medra.app.ui.home.HomeItem
import dev.medra.app.ui.home.HomeLayout
import dev.medra.app.ui.home.allItems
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

  /** Whether placing it may ask the person something on screen (Android's permission, a widget's own settings). */
  val needsFront: Boolean get() = false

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

/** A picture from an https address, kept on the phone. */
object ImagePlacer : HomePlacer {
  override val id = "image"

  override suspend fun describe(context: Context) = AddonInfo(id, "Picture from the internet", "url (required): the https address of the image itself; name (optional): a short name, to find it later")

  override suspend fun place(context: Context, params: JsonObject): PhoneResult {
    val file = AgentPictures.fetch(context.applicationContext, params.text("url"))
      ?: return PhoneResult(false, PhoneResult.FAILED, error = "the picture could not be downloaded from that address")
    val key = UUID.randomUUID().toString().take(8)
    var result = PhoneResult(false, PhoneResult.FAILED, error = "no home")
    val after = HomeActions.edit(context) { l -> l.applyHomeAction(HomeKind.AddImage, null, params.text("name"), key, file = file).also { result = it.second }.first }
    val told = confirmed(after, result, key)
    if (!told.done) AgentPictures.drop(context.applicationContext, file)
    return told
  }
}

/** Another app's widget, which Android may ask the person to allow. */
object WidgetAddon : HomePlacer {
  override val id = "widget"
  override val needsFront = true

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
  fun needsFront(kind: String, params: JsonObject): Boolean {
    if (AddonKind.of(kind) != AddonKind.Place) return false
    return find(params.text("addon"))?.needsFront == true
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
  private suspend fun find(context: Context, query: String): PhoneResult {
    val words = query.lowercase()
    val infos = placers.map { it.describe(context) }.filter { words.isEmpty() || (it.id + " " + it.name + " " + it.options.joinToString(" ")).lowercase().contains(words) }
    val named = HomeActions.current(context)?.allItems().orEmpty().filterIsInstance<HomeItem.Generic>().mapNotNull { g -> g.values["text"]?.takeIf { it.isNotBlank() } ?: if (g.kind == GenericPieces.CLOCK) "clock" else null }
    return PhoneResult(true, result = JsonObject(mapOf(
      "addons" to JsonArray(infos.map { i ->
        JsonObject(mapOf("id" to JsonPrimitive(i.id), "name" to JsonPrimitive(i.name), "takes" to JsonPrimitive(i.takes), "options" to JsonArray(i.options.map { JsonPrimitive(it) })))
      }),
      "onHome" to JsonArray(named.map { JsonPrimitive(it) }),
    )))
  }

  private suspend fun change(context: Context, kind: HomeKind, p: JsonObject): PhoneResult {
    var result = PhoneResult(false, PhoneResult.FAILED, error = "no home")
    val after = HomeActions.edit(context) { l ->
      l.applyHomeAction(kind, null, p.text("name"), "", (p["page"] as? JsonPrimitive)?.intOrNull, (p["row"] as? JsonPrimitive)?.intOrNull, (p["col"] as? JsonPrimitive)?.intOrNull).also { result = it.second }.first
    }
    return if (after == null) PhoneResult(false, PhoneResult.FAILED, error = "no home") else result
  }
}
