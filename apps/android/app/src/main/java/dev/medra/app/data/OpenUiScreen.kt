package dev.medra.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.medra.app.contract.Contract
import dev.medra.app.contract.Piece
import dev.openui.lang.ActionValue
import dev.openui.lang.Address
import dev.openui.lang.Binding
import dev.openui.lang.Component
import dev.openui.lang.OpenUiError
import dev.openui.lang.Session
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What a model's OpenUI text became: the piece to draw, and what the reader reported on the way. A screen that has
 * a [live] session reads both from it, so a tap that changes a `$variable` changes the piece in place, and whatever
 * draws it recomposes only where the new piece differs from the old one.
 */
class OpenUiScreen(private val first: Piece?, private val firstErrors: List<OpenUiError>, val live: LiveScreen? = null) {
  val piece: Piece? get() = live?.piece ?: first
  val errors: List<OpenUiError> get() = live?.errors ?: firstErrors
}

/** What the pieces call when the person changes a value. */
interface LiveHandle {
  /**
   * Writes [value] to the `$variable` the screen bound to [key] of the piece [id]. False when nothing was bound there,
   * so the piece can do what it did before variables: tell the assistant.
   */
  fun write(id: String, key: String, value: Any?): Boolean

  /** The screen's `$variables` by name (without the `$`), for a free-form part that reads them. */
  fun variables(): Map<String, Any?> = emptyMap()

  /** Moves on every change of the screen's state, so what reads [variables] is drawn again. */
  val version: Int get() = 0

  /** Sets a `$variable` by name, as a free-form part does. False when the screen declares none by that name. */
  fun set(name: String, value: Any?): Boolean = false

  /** Whether [key] of the piece [id] is bound to a `$variable`, so a pick or a tick there stays on the screen. */
  fun binds(id: String, key: String): Boolean = false

  /** What the action of the piece [id] does when it is tapped, or null when it has none. */
  fun action(id: String): ActionReach? = null
}

/**
 * Where the action a model gave a piece reaches: this screen only, the agent (a new message), somewhere else (a link), or
 * a page written for the thing, over the conversation ([Page], `@Open`).
 */
enum class ActionReach { Local, Asks, Opens, Page }

/**
 * `@Open` opens a page about the thing, `@ToAssistant` asks the agent, `@OpenUrl` opens a link, and `@Set`, `@Reset` and
 * `@Run` stay on the screen.
 */
fun reachOf(action: ActionValue): ActionReach = when {
  action.actions.any { it.name == "Open" } -> ActionReach.Page
  action.actions.any { it.name == "ToAssistant" } -> ActionReach.Asks
  action.actions.any { it.name == "OpenUrl" } -> ActionReach.Opens
  else -> ActionReach.Local
}

/** How an item that carries its own action is named, for [LiveHandle.action] and a tap: `places#items/2`. */
fun itemKey(id: String, prop: String, index: Int) = "$id#$prop/$index"

/** The piece a session shows now, kept up to date as the session's state changes. */
class LiveScreen internal constructor(private val session: Session) : LiveHandle {
  private var shown by mutableStateOf(OpenUiMapper.read(session))

  val piece: Piece? get() = shown.piece
  val errors: List<OpenUiError> get() = shown.errors

  private var changes by androidx.compose.runtime.mutableIntStateOf(0)

  override val version: Int get() = changes

  init {
    session.onChange = {
      shown = OpenUiMapper.read(session)
      changes++
    }
  }

  override fun write(id: String, key: String, value: Any?) = session.write(id, key, value)

  override fun variables(): Map<String, Any?> = session.state.mapKeys { it.key.removePrefix("$") }

  override fun set(name: String, value: Any?): Boolean = session.set(name, value)

  override fun binds(id: String, key: String): Boolean = key in shown.bound[id].orEmpty()

  override fun action(id: String): ActionReach? = shown.actions[id]
}

/**
 * Turns the tree the OpenUI reader produces into the pieces the app already draws. The library is derived from
 * the contract, so a component is the piece of the same name and its props are the piece's fields. A piece the person
 * can press, or whose value is a `$variable`, keeps the name of its statement (or its path, when it was written inline)
 * as its id, and what the person does goes back to the session with it. A bound prop becomes the variable's current value.
 */
object OpenUiMapper {
  fun screen(session: Session): OpenUiScreen {
    val live = LiveScreen(session)
    return OpenUiScreen(live.piece, live.errors, live)
  }

  /**
   * [bound] holds, by piece id, the props bound to a `$variable`; [actions], by piece id, where its action reaches. Both
   * say before a tap what it will do, so the piece can look like it (ui/render/Taps.kt).
   */
  internal class Read(val piece: Piece?, val errors: List<OpenUiError>, val bound: Map<String, Set<String>> = emptyMap(), val actions: Map<String, ActionReach> = emptyMap())

  /** The components that hold others and group the buttons and rows inside them. */
  private val containers = setOf("Reply", "Card", "Group")

  internal fun read(session: Session): Read {
    val rendered = session.render()
    val root = rendered.root?.takeIf { it.rendered }
    val rejected = ArrayList<OpenUiError>()
    val wiring = Wiring()
    val piece = root?.let { clean(piece(it, Address.ROOT, rendered.state, wiring), rejected) }?.let { Contract.json.decodeFromJsonElement(Piece.serializer(), it) }
    return Read(piece, rendered.errors + rejected, wiring.bound, wiring.actions)
  }

  /**
   * The contract decoder is strict, and a text that is still arriving can hold half a value (`"r"` on its way to
   * `"rain"`). A piece that does not decode is left out and reported, like the reader does with a bad component.
   */
  private fun clean(json: JsonObject, rejected: MutableList<OpenUiError>): JsonObject? {
    val kids = json["children"] as? JsonArray
    // A detail picks a child by its place, so a child that is left out keeps its place as an empty group.
    val keepPlace = (json["type"] as? JsonPrimitive)?.content == "detail"
    val blank = JsonObject(mapOf("type" to JsonPrimitive("group"), "children" to JsonArray(emptyList())))
    val node = if (kids == null) json else JsonObject(json + ("children" to JsonArray(kids.mapNotNull { (it as? JsonObject)?.let { k -> clean(k, rejected) ?: blank.takeIf { keepPlace } } })))
    return try {
      Contract.json.decodeFromJsonElement(Piece.serializer(), node)
      node
    } catch (e: SerializationException) {
      rejected += OpenUiError("host", "invalid-piece", component = (json["type"] as? JsonPrimitive)?.content, message = e.message ?: "")
      null
    }
  }

  /** What the pieces read so far are wired to, by id. */
  private class Wiring {
    val bound = HashMap<String, Set<String>>()
    val actions = HashMap<String, ActionReach>()
  }

  private fun piece(c: Component, address: String, state: Map<String, Any?>, wiring: Wiring? = null): JsonObject {
    val out = LinkedHashMap<String, JsonElement>()
    // The reply has no frame: it is a group, one piece under another.
    out["type"] = JsonPrimitive(if (c.type == "Reply") "group" else c.type.replaceFirstChar { it.lowercase() })
    // Items that carry an action of their own (a carousel card that opens its page), by prop and index.
    val itemActions = c.props.flatMap { (k, v) -> (v as? List<*>)?.mapIndexedNotNull { i, x -> ((x as? Map<*, *>)?.get("action") as? ActionValue)?.let { Triple(k, i, it) } }.orEmpty() }
    val interactive = c.props["action"] is ActionValue || c.props.values.any { it is Binding } || c.refs.isNotEmpty() || itemActions.isNotEmpty()
    if (interactive) {
      val id = c.statementId ?: address
      out["id"] = JsonPrimitive(id)
      if (wiring != null) {
        val keys = c.props.filterValues { it is Binding }.keys + c.refs.keys
        if (keys.isNotEmpty()) wiring.bound[id] = keys
        (c.props["action"] as? ActionValue)?.let { wiring.actions[id] = reachOf(it) }
        itemActions.forEach { (k, i, a) -> wiring.actions[itemKey(id, k, i)] = reachOf(a) }
      }
    }
    // A container keeps its statement as its id, so what the person chose among its buttons is kept by that name.
    else if (c.statementId != null && c.type in containers) out["id"] = JsonPrimitive(c.statementId)
    for ((k, v) in c.props) {
      if (k == "action") continue
      val value = when (v) {
        is Binding -> bound(c, k, state[v.name])
        is Component -> if (v.rendered) piece(v, Address.child(address, k), state, wiring) else JsonNull
        is List<*> -> JsonArray(v.mapIndexedNotNull { i, x -> (if (x is Component) (if (x.rendered) piece(x, Address.child(address, k, i), state, wiring) else JsonNull) else value(x)).takeIf { it !is JsonNull } })
        else -> value(v)
      }
      if (value !is JsonNull) out[k] = value
    }
    // A choice always has a pick, and its variable may not have a value yet.
    if (c.type == "Choice" && "selected" !in out) out["selected"] = JsonPrimitive(0)
    (out["fields"] as? JsonArray)?.takeIf { c.type == "Form" }?.let { out["fields"] = fields(it) }
    return JsonObject(out)
  }

  /** What a variable holds, as the prop it is bound to needs it. A value of the wrong kind is left out rather than dropping the piece. */
  private fun bound(c: Component, prop: String, v: Any?): JsonElement =
    when (prop) {
      "selected" -> index(v, labels(c)).let { if (it == null) JsonNull else JsonPrimitive(it) }
      "ticked", "picked" -> if (v is List<*>) JsonArray(v.filterNotNull().map { JsonPrimitive(text(it)) }) else JsonNull
      else -> value(v)
    }

  /** The names an option can be picked by, in order, so a variable holding "Martes" picks the same option as 1 does. */
  private fun labels(c: Component): List<String> {
    fun of(list: Any?, key: String) = (list as? List<*>)?.map { ((it as? Map<*, *>)?.get(key) ?: it)?.let(::text) ?: "" } ?: emptyList()
    return when (c.type) {
      "Tabs", "Chips" -> of(c.props["options"], "label")
      "Carousel" -> of(c.props["items"], "title")
      "Choice" -> of(c.props["options"], "")
      "Days", "Slots" -> of(c.props["items"], "label")
      else -> emptyList()
    }
  }

  private fun index(v: Any?, labels: List<String>): Int? =
    when (v) {
      is Double -> if (v == Math.floor(v) && v >= 0 && v < 1e9) v.toInt() else null
      is String -> labels.indexOf(v).takeIf { it >= 0 } ?: v.toDoubleOrNull()?.let { index(it, labels) }
      else -> null
    }

  private fun text(v: Any): String = if (v is Double && v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong().toString() else v.toString()

  /** A field that a variable fills: a slider takes a number, a text or select a string, a switch a yes or no. */
  private fun fields(all: JsonArray): JsonArray =
    JsonArray(
      all.map { f ->
        val o = f as? JsonObject ?: return@map f
        val kind = (o["kind"] as? JsonPrimitive)?.content
        fun number(key: String, fallback: Double) = ((o[key] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: fallback).let { if (it == Math.floor(it)) JsonPrimitive(it.toLong()) else JsonPrimitive(it) }
        when (kind) {
          "slider" -> JsonObject(o + ("value" to number("value", (o["min"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0)))
          "text", "select" -> JsonObject(o + ("value" to JsonPrimitive((o["value"] as? JsonPrimitive)?.content ?: "")))
          "switch" -> JsonObject(o + ("on" to JsonPrimitive((o["on"] as? JsonPrimitive)?.content.let { it == "true" })))
          else -> f
        }
      },
    )

  internal fun value(v: Any?): JsonElement =
    when (v) {
      is Component -> if (v.rendered) piece(v, Address.ROOT, emptyMap()) else JsonNull
      is String -> JsonPrimitive(v)
      is Boolean -> JsonPrimitive(v)
      is Double -> JsonPrimitive(if (v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong() else v)
      is List<*> -> JsonArray(v.map(::value).filter { it !is JsonNull })
      is Map<*, *> -> JsonObject(v.entries.mapNotNull { (k, x) -> value(x).takeIf { it !is JsonNull }?.let { k.toString() to it } }.toMap())
      is Binding, is ActionValue -> JsonNull
      else -> JsonNull
    }
}
