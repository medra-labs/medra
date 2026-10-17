package dev.openui.lang

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** One positional prop of a component, a function or an action. */
class PropDef(val name: String, val schema: JsonObject, val required: Boolean, val bindable: Boolean) {
  val default: JsonElement? get() = schema["default"]
}

/** A component, a custom function or a custom action: props in positional order. */
class CallDef(val name: String, val props: List<PropDef>, val returns: JsonObject? = null)

/**
 * A LibrarySpec (prompt.md, section 2): the validation schema is the single source of truth for what a
 * component's arguments mean. The key order of `properties` is the positional order.
 */
class Library(val spec: JsonObject) {
  private val schema: JsonObject = spec["schema"]?.jsonObject ?: JsonObject(emptyMap())
  private val defs: JsonObject = schema["\$defs"]?.jsonObject ?: JsonObject(emptyMap())
  private val signatures: JsonObject = spec["components"]?.jsonObject ?: JsonObject(emptyMap())

  /** The root component, used to find the entry when there is no `root` statement. */
  val root: String? = (spec["root"] as? JsonPrimitive)?.content

  val id: String? = (spec["id"] as? JsonPrimitive)?.content

  val components: Map<String, CallDef> = LinkedHashMap<String, CallDef>().also { out ->
    val names = schema["properties"]?.jsonObject?.keys ?: emptySet()
    for (name in names) {
      val def = defs[name] as? JsonObject ?: continue
      val bound = bindableProps(signatures[name]?.jsonObject?.get("signature")?.let { (it as JsonPrimitive).content })
      out[name] = callDef(name, def, bound)
    }
  }

  val functions: Map<String, CallDef> = paramDefs("functions")

  val actions: Map<String, CallDef> = paramDefs("actions")

  private fun paramDefs(key: String): Map<String, CallDef> {
    val out = LinkedHashMap<String, CallDef>()
    val section = schema[key] as? JsonObject ?: return out
    for ((name, e) in section) {
      val o = e.jsonObject
      val params = o["params"] as? JsonObject ?: JsonObject(emptyMap())
      out[name] = callDef(name, params, emptySet(), o["returns"] as? JsonObject)
    }
    return out
  }

  private fun callDef(name: String, def: JsonObject, bound: Set<String>, returns: JsonObject? = null): CallDef {
    val props = def["properties"] as? JsonObject ?: JsonObject(emptyMap())
    val required = (def["required"] as? JsonArray)?.map { (it as JsonPrimitive).content }?.toSet() ?: emptySet()
    return CallDef(name, props.map { (k, v) -> PropDef(k, v.jsonObject, k in required, k in bound) }, returns)
  }

  /** Bindable props are the ones whose signature prints `$binding<...>`. The schema has no marker for them. */
  private fun bindableProps(signature: String?): Set<String> {
    if (signature == null) return emptySet()
    return Regex("(\\w+)\\??:\\s*\\\$binding<").findAll(signature).map { it.groupValues[1] }.toSet()
  }

  fun component(name: String): CallDef? = components[name]

  fun isComponent(name: String) = name in components

  /** The definition a `$ref` such as `#/$defs/Card` points at. */
  fun resolve(ref: String): JsonObject? = defs[ref.substringAfterLast('/')] as? JsonObject

  fun refName(schema: JsonObject): String? = (schema["\$ref"] as? JsonPrimitive)?.content?.substringAfterLast('/')

  /** True when every option of the schema is a `$ref` to a component: a slot for components only. */
  fun isComponentSlot(schema: JsonObject): Boolean {
    val options = options(schema) ?: return false
    return options.isNotEmpty() && options.all { refName(it)?.let(::isComponent) == true }
  }

  /** True when every option of the schema is a `$ref` to an action. */
  fun isActionSlot(schema: JsonObject): Boolean {
    val options = options(schema) ?: return false
    return options.isNotEmpty() && options.all { refName(it)?.let(::isActionName) == true }
  }

  fun isActionName(name: String) = name == "ActionExpression" || name == "OpenUrl" || name == "ToAssistant" || name in actions

  private fun options(schema: JsonObject): List<JsonObject>? {
    if (schema["\$ref"] != null) return listOf(schema)
    val any = schema["anyOf"] as? JsonArray ?: return null
    return any.map { it.jsonObject }
  }

  /** A short signature for error hints: prop names only, required ones starred. */
  fun hint(def: CallDef) = "Signature: ${def.name}(" + def.props.joinToString(", ") { it.name + if (it.required) "*" else "" } + ")"

  companion object {
    fun parse(json: String): Library = Library(Json.parseToJsonElement(json).jsonObject)
  }
}
