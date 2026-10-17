package dev.openui.lang

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The canonical JSON of the conformance fixtures (spec/fixtures/1.0/README.md): the tree with props that are
 * null or absent left out, actions as `{ actions: [{ action, args }] }` and bindings as `{ $binding }`.
 */
class Summary internal constructor(private val program: Program, private val runtime: Runtime, private val interpreter: Interpreter) {
  fun tree(c: Component?): JsonElement = if (c == null || !c.rendered) JsonNull else component(c)

  private fun component(c: Component): JsonObject {
    val props = LinkedHashMap<String, JsonElement>()
    for ((k, v) in c.props) if (v != null) props[k] = value(v)
    return JsonObject(linkedMapOf("type" to JsonPrimitive(c.type), "props" to JsonObject(props)))
  }

  fun value(v: Any?): JsonElement =
    when (v) {
      null -> JsonNull
      is Component -> if (v.rendered) component(v) else JsonNull
      is Binding -> JsonObject(mapOf("\$binding" to JsonPrimitive(v.name)))
      is ActionValue -> JsonObject(mapOf("actions" to JsonArray(v.actions.map(::action))))
      is String -> JsonPrimitive(v)
      is Boolean -> JsonPrimitive(v)
      is Double -> JsonPrimitive(if (v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong() else v)
      is List<*> -> JsonArray(v.map { value(it) })
      is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> k.toString() to value(x) })
      else -> JsonNull
    }

  private fun action(a: ActionCall): JsonObject {
    val args: List<Any?> =
      when (a.name) {
        "Run" -> a.args.map { (it as? Expr.Ref)?.name }
        "Set", "Reset" -> a.args.mapIndexed { i, e -> if (e is Expr.State && (a.name == "Reset" || i == 0)) e.name else interpreter.eval(e, a.scope) }
        // The message and the url are text, and the message is there even when the call gave none.
        "ToAssistant" -> {
          val message = a.args.getOrNull(0)?.let { interpreter.eval(it, a.scope) }
          val context = a.args.getOrNull(1)?.let { interpreter.eval(it, a.scope) }
          if (context == null) listOf(Js.toStr(message)) else listOf(Js.toStr(message), context)
        }
        "OpenUrl" -> listOf(Js.toStr(a.args.getOrNull(0)?.let { interpreter.eval(it, a.scope) }))
        else -> a.args.map { interpreter.eval(it, a.scope) }
      }
    return JsonObject(mapOf("action" to JsonPrimitive(a.name), "args" to JsonArray(args.map { value(it) })))
  }
}
