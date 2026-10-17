package dev.medra.app.data

import dev.medra.app.contract.Contract
import dev.medra.app.contract.Piece
import dev.openui.lang.ActionValue
import dev.openui.lang.Binding
import dev.openui.lang.Component
import dev.openui.lang.OpenUiError
import dev.openui.lang.Session
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What a model's OpenUI text became: the piece to draw, and what the reader reported on the way. */
class OpenUiScreen(val piece: Piece?, val errors: List<OpenUiError>)

/**
 * Turns the tree the OpenUI reader produces into the pieces the app already draws. The library is derived from
 * the contract, so a component is the piece of the same name and its props are the piece's fields. A pressed
 * piece keeps the name of its statement as its id, and the person's tap goes back to the session with it.
 */
object OpenUiMapper {
  fun screen(session: Session): OpenUiScreen {
    val rendered = session.render()
    val root = rendered.root?.takeIf { it.rendered }
    val piece = root?.let { Contract.json.decodeFromJsonElement(Piece.serializer(), piece(it)) }
    return OpenUiScreen(piece, rendered.errors)
  }

  private fun piece(c: Component): JsonObject {
    val out = LinkedHashMap<String, JsonElement>()
    out["type"] = JsonPrimitive(c.type.replaceFirstChar { it.lowercase() })
    if (c.props["action"] is ActionValue && c.statementId != null) out["id"] = JsonPrimitive(c.statementId)
    for ((k, v) in c.props) {
      if (k == "action") continue
      val value = value(v)
      if (value !is JsonNull) out[k] = value
    }
    return JsonObject(out)
  }

  private fun value(v: Any?): JsonElement =
    when (v) {
      is Component -> if (v.rendered) piece(v) else JsonNull
      is String -> JsonPrimitive(v)
      is Boolean -> JsonPrimitive(v)
      is Double -> JsonPrimitive(if (v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong() else v)
      is List<*> -> JsonArray(v.map(::value).filter { it !is JsonNull })
      is Map<*, *> -> JsonObject(v.entries.mapNotNull { (k, x) -> value(x).takeIf { it !is JsonNull }?.let { k.toString() to it } }.toMap())
      is Binding, is ActionValue -> JsonNull
      else -> JsonNull
    }
}
