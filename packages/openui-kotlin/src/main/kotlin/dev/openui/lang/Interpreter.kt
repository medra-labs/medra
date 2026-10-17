package dev.openui.lang

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The result of reading a program: the tree and everything the spec says is reported with it. */
class Rendered(
  val root: Component?,
  val errors: List<OpenUiError>,
  val unresolved: Set<String>,
  val orphans: Set<String>,
  val incomplete: Boolean,
  val state: Map<String, Any?>,
)

/**
 * Evaluates a program into a tree (language.md, sections 2, 3 and 8). It never throws on what a model wrote:
 * a mistake removes the smallest unit and is reported.
 */
internal class Interpreter(private val program: Program, private val runtime: Runtime, private val final: Boolean) {
  private val library = program.library
  private val errors = LinkedHashSet<OpenUiError>()
  private val evaluating = ArrayList<String>()
  private val currentStatement: String? get() = evaluating.lastOrNull()

  fun render(): Rendered =
    try {
      renderTree()
    } catch (e: Throwable) {
      // Nothing a model writes may crash the host (language.md, section 10).
      errors += OpenUiError("parser", "parse-exception", message = e.message ?: e.javaClass.simpleName)
      Rendered(null, errors.toList(), program.unresolved, program.orphans, program.incomplete, LinkedHashMap(runtime.state))
    }

  private fun renderTree(): Rendered {
    initState()
    var root: Component? = null
    val entry = program.entry
    if (entry == null) {
      if (final) { if (program.hasText && program.statements.isEmpty()) errors += OpenUiError("parser", "parse-failed", message = "the response has text but no statements") else fatalNoRoot() }
    } else {
      when (val v = statementValue(entry.statement.id)) {
        is Component -> {
          root = v
          if (entry.fallback && final) errors += noRoot("warning")
        }
        else -> if (final) fatalNoRoot()
      }
    }
    return Rendered(root, errors.toList(), program.unresolved + cycleUnresolved, program.orphans, program.incomplete, LinkedHashMap(runtime.state))
  }

  private fun noRoot(severity: String?) = OpenUiError("parser", "no-root", null, message = "no usable entry", severity = severity)

  private fun fatalNoRoot() { errors += noRoot(null) }

  /** A state declaration gives the default only when the variable has no value yet. */
  private fun initState() {
    for (name in program.stateNames) if (name !in runtime.state) runtime.state[name] = null
    for (s in program.byId.values) {
      if (program.kind(s) != Kind.STATE) continue
      if (runtime.state[s.id] != null || s.id in declared) continue
      declared += s.id
      runtime.state[s.id] = clean(withStatement(s.id) { eval(s.expr, emptyMap(), false) })
    }
  }

  private val declared = HashSet<String>()

  /** Names that closed a reference cycle: unresolved at that point (language.md, 2.3). */
  private val cycleUnresolved = LinkedHashSet<String>()

  private fun clean(v: Any?): Any? = if (v === Unresolved || v === Dropped) null else v

  private inline fun <R> withStatement(id: String, block: () -> R): R {
    evaluating += id
    try { return block() } finally { evaluating.removeAt(evaluating.lastIndex) }
  }

  fun statementValue(id: String, valuePos: Boolean = false): Any? {
    val s = program.byId[id] ?: return Unresolved
    if (id in evaluating) { cycleUnresolved += id; return Unresolved } // the reference that closes a cycle
    return when (program.kind(s)) {
      Kind.QUERY -> queryValue(s)
      Kind.MUTATION -> (runtime.mutations[id] ?: MutationState()).toValue()
      else -> withStatement(id) {
        val v = eval(s.expr, emptyMap(), valuePos)
        if (v is Component && v.statementId == null && s.expr is Expr.Call) Component(v.type, v.props, id, v.rendered) else v
      }
    }
  }

  private fun queryValue(s: Statement): Any? {
    if (s.id in runtime.queryResults) return runtime.queryResults[s.id]
    val call = s.expr as Expr.Call
    return withStatement(s.id) { call.args.getOrNull(2)?.let { clean(eval(it, emptyMap(), false)) } }
  }

  // ── expressions ────────────────────────────────────────────────────────

  fun eval(e: Expr, scope: Map<String, Any?>, valuePos: Boolean): Any? =
    when (e) {
      is Expr.Lit -> e.value
      is Expr.Arr -> e.items.map { eval(it, scope, true) }.filter { it !== Unresolved && it !== Dropped }
      is Expr.Obj -> LinkedHashMap<String, Any?>().also { m -> e.entries.forEach { (k, v) -> m[k] = clean(eval(v, scope, false)) } }
      is Expr.Ref -> if (e.name in scope) scope[e.name] else statementValue(e.name, valuePos)
      is Expr.State -> runtime.state[e.name]
      is Expr.Call -> call(e, scope, valuePos)
      is Expr.Func -> func(e, scope)
      is Expr.Unary -> {
        val v = clean(eval(e.operand, scope, false))
        if (e.op == "!") !Js.truthy(v) else -Js.toNumber(v)
      }
      is Expr.Binary -> binary(e, scope)
      is Expr.Ternary -> if (Js.truthy(clean(eval(e.cond, scope, false)))) eval(e.then, scope, false) else eval(e.otherwise, scope, false)
      is Expr.Member -> member(clean(eval(e.target, scope, false)), e.field)
      is Expr.Index -> index(clean(eval(e.target, scope, false)), clean(eval(e.index, scope, false)))
      is Expr.Assign -> eval(e.value, scope, false)
    }

  private fun binary(e: Expr.Binary, scope: Map<String, Any?>): Any? {
    val l = clean(eval(e.left, scope, false))
    when (e.op) {
      "&&" -> return if (!Js.truthy(l)) l else clean(eval(e.right, scope, false))
      "||" -> return if (Js.truthy(l)) l else clean(eval(e.right, scope, false))
    }
    val r = clean(eval(e.right, scope, false))
    return when (e.op) {
      "+" -> if (l is String || r is String) Js.toStr(l) + Js.toStr(r) else Js.toNumber(l) + Js.toNumber(r)
      "-" -> Js.toNumber(l) - Js.toNumber(r)
      "*" -> Js.toNumber(l) * Js.toNumber(r)
      "/" -> Js.toNumber(r).let { d -> if (d == 0.0) 0.0 else Js.toNumber(l) / d }
      "%" -> Js.toNumber(r).let { d -> if (d == 0.0) 0.0 else Js.toNumber(l) % d }
      "==" -> Js.looseEquals(l, r)
      "!=" -> !Js.looseEquals(l, r)
      ">" -> Js.toNumber(l) > Js.toNumber(r)
      "<" -> Js.toNumber(l) < Js.toNumber(r)
      ">=" -> Js.toNumber(l) >= Js.toNumber(r)
      "<=" -> Js.toNumber(l) <= Js.toNumber(r)
      else -> null
    }
  }

  private fun member(target: Any?, field: String): Any? =
    when (target) {
      null -> null
      is Map<*, *> -> target[field]
      is List<*> -> if (field == "length") target.size.toDouble() else target.map { elementField(it, field) }
      is String -> if (field == "length") target.length.toDouble() else null
      else -> null
    }

  /** A field of one element in a pluck: an object's key, or a position in an element that is itself a list. */
  private fun elementField(e: Any?, field: String): Any? =
    when (e) {
      is Map<*, *> -> e[field]
      is List<*> -> field.toIntOrNull()?.let { e.getOrNull(it) }
      else -> null
    }

  private fun index(target: Any?, idx: Any?): Any? {
    if (target == null || idx == null) return null
    return when (target) {
      is List<*> -> {
        val i = Js.toNumber(idx)
        if (i == Math.floor(i) && i >= 0 && i < target.size) target[i.toInt()] else null
      }
      is Map<*, *> -> target[Js.toStr(idx)]
      else -> null
    }
  }

  // ── calls ──────────────────────────────────────────────────────────────

  private fun call(e: Expr.Call, scope: Map<String, Any?>, valuePos: Boolean): Any? =
    when (e.name) {
      "Query", "Mutation" -> {
        if (valuePos) { report("parser", "inline-reserved", message = "${e.name} is only valid as a whole statement"); Dropped } else null
      }
      "Action" -> ActionValue(flattenActions(e.args.map { eval(it, scope, false) }))
      else -> component(e, scope, valuePos)
    }

  private fun flattenActions(values: List<Any?>): List<ActionCall> =
    values.flatMap { v ->
      when (v) {
        is ActionValue -> v.actions
        is List<*> -> flattenActions(v)
        else -> emptyList()
      }
    }

  private fun report(source: String, code: String, component: String? = null, path: String? = null, message: String = "", hint: String? = null) {
    errors += OpenUiError(source, code, currentStatement, component, path, message, hint)
  }

  private fun component(e: Expr.Call, scope: Map<String, Any?>, valuePos: Boolean): Any? {
    val def = library.component(e.name)
    if (def == null) {
      report("parser", "unknown-component", e.name, message = "unknown component ${e.name}", hint = "Available: " + library.components.keys.joinToString(", "))
      return if (valuePos) Dropped else Component(e.name, emptyMap(), null, rendered = false)
    }
    if (e.args.size > def.props.size) report("parser", "excess-args", e.name, message = "${e.name} takes ${def.props.size} arguments", hint = library.hint(def))
    val props = LinkedHashMap<String, Any?>()
    for ((i, prop) in def.props.withIndex()) {
      val argExpr = e.args.getOrNull(i)
      val path = "/" + prop.name
      if (argExpr == null) {
        if (prop.required && !fillDefault(prop, props)) return missing("missing-required", e, prop, path, def)
        continue
      }
      if (prop.bindable && argExpr is Expr.State) { props[prop.name] = Binding(argExpr.name); continue }
      val raw = eval(argExpr, scope, true)
      if (raw === Unresolved || raw === Dropped) {
        if (prop.required && !fillDefault(prop, props)) {
          if (final && raw === Dropped) return missing("missing-required", e, prop, path, def)
          if (!final) return Dropped
          return missing("missing-required", e, prop, path, def)
        }
        continue
      }
      if (raw == null) {
        if (prop.required && !fillDefault(prop, props)) return missing("null-required", e, prop, path, def)
        continue
      }
      when (val c = check(raw, prop.schema, path, e.name)) {
        is Checked.Ok -> props[prop.name] = c.value
        is Checked.Mismatch -> {
          report("parser", "type-mismatch", e.name, path, "${prop.name} does not match its type", library.hint(def))
          if (!fillDefault(prop, props) && prop.required) return Dropped
        }
      }
    }
    return Component(e.name, props)
  }

  private fun missing(code: String, e: Expr.Call, prop: PropDef, path: String, def: CallDef): Any? {
    report("parser", code, e.name, path, "missing required field \"$path\"", library.hint(def))
    return Dropped
  }

  private fun fillDefault(prop: PropDef, props: MutableMap<String, Any?>): Boolean {
    val d = prop.default ?: return false
    props[prop.name] = fromJson(d)
    return true
  }

  private sealed interface Checked {
    class Ok(val value: Any?) : Checked

    data object Mismatch : Checked
  }

  /** Checks a value against a prop's schema (language.md, 8.2 and 8.4). Array items are checked one by one. */
  private fun check(v: Any?, schema: JsonObject, path: String, componentName: String): Checked {
    val ref = library.refName(schema)
    if (ref != null) {
      if (library.isComponent(ref)) return if (v is Component) Checked.Ok(v) else Checked.Mismatch
      if (library.isActionName(ref)) return if (v is ActionValue || (v is List<*> && v.all { it is ActionValue })) Checked.Ok(v) else Checked.Mismatch
      val target = library.resolve("#/\$defs/$ref") ?: return Checked.Ok(v)
      return check(v, target, path, componentName)
    }
    (schema["anyOf"] as? JsonArray)?.let { options ->
      val objs = options.map { it as JsonObject }
      if (library.isComponentSlot(schema)) return if (v is Component) Checked.Ok(v) else Checked.Mismatch
      if (library.isActionSlot(schema)) return if (v is ActionValue) Checked.Ok(v) else Checked.Mismatch
      for (o in objs) if (check(v, o, path, componentName) is Checked.Ok) return Checked.Ok(v)
      return Checked.Mismatch
    }
    schema["const"]?.let { c -> return if (jsonEquals(c, v)) Checked.Ok(v) else Checked.Mismatch }
    (schema["enum"] as? JsonArray)?.let { values ->
      return if (!final || values.any { jsonEquals(it, v) }) Checked.Ok(v) else Checked.Mismatch
    }
    return when ((schema["type"] as? JsonPrimitive)?.content) {
      "string" -> if (v is String) Checked.Ok(v) else Checked.Mismatch
      "number" -> if (v is Double) Checked.Ok(v) else Checked.Mismatch
      "integer" -> if (v is Double && v == Math.floor(v)) Checked.Ok(v) else Checked.Mismatch
      "boolean" -> if (v is Boolean) Checked.Ok(v) else Checked.Mismatch
      "object" -> if (v is Map<*, *>) Checked.Ok(v) else Checked.Mismatch
      "array" -> {
        if (v !is List<*>) return Checked.Mismatch
        val items = schema["items"] as? JsonObject ?: return Checked.Ok(v)
        val kept = ArrayList<Any?>()
        v.forEachIndexed { i, item ->
          if (item == null) { kept += null; return@forEachIndexed }
          when (check(item, items, "$path/$i", componentName)) {
            is Checked.Ok -> kept += item
            is Checked.Mismatch -> report("parser", "type-mismatch", componentName, "$path/$i", "item $i does not match its type")
          }
        }
        Checked.Ok(kept)
      }
      else -> Checked.Ok(v)
    }
  }

  private fun jsonEquals(j: JsonElement, v: Any?): Boolean =
    when {
      j is JsonNull -> v == null
      j is JsonPrimitive && j.isString -> v is String && v == j.content
      j is JsonPrimitive -> when (v) {
        is Double -> j.content.toDoubleOrNull() == v
        is Boolean -> j.content == v.toString()
        else -> false
      }
      else -> false
    }

  internal fun fromJson(j: JsonElement): Any? =
    when (j) {
      is JsonNull -> null
      is JsonPrimitive -> if (j.isString) j.content else j.content.toBooleanStrictOrNull() ?: j.content.toDoubleOrNull()
      is JsonArray -> j.map { fromJson(it) }
      is JsonObject -> LinkedHashMap<String, Any?>().also { m -> j.forEach { (k, v) -> m[k] = fromJson(v) } }
    }

  // ── functions and actions ──────────────────────────────────────────────

  private val actionNames = setOf("Set", "Reset", "Run", "ToAssistant", "OpenUrl")

  private fun func(e: Expr.Func, scope: Map<String, Any?>): Any? {
    if (e.name in actionNames || e.name in library.actions) return ActionValue(listOf(ActionCall(e.name, e.args, scope)))
    return if (Builtins.isBuiltin(e.name)) Builtins.call(e.name, e.args, scope, this) else custom(e, scope)
  }

  /** A custom function of the library: arguments are checked like component props (language.md, 3.6). */
  private fun custom(e: Expr.Func, scope: Map<String, Any?>): Any? {
    val def = library.functions[e.name]
    if (def == null) {
      report("parser", "unknown-function", message = "unknown function @${e.name}", hint = "Available: " + library.functions.keys.joinToString(", "))
      return null
    }
    if (e.args.size > def.props.size) report("parser", "excess-args", message = "@${e.name} takes ${def.props.size} arguments")
    val params = LinkedHashMap<String, Any?>()
    for ((i, prop) in def.props.withIndex()) {
      val argExpr = e.args.getOrNull(i)
      val default = prop.default?.let { fromJson(it) }
      if (argExpr == null) {
        if (default != null) params[prop.name] = default
        else if (prop.required) { report("parser", "missing-required", path = "/" + prop.name, message = "missing required argument ${prop.name}"); return null }
        continue
      }
      val v = clean(eval(argExpr, scope, false))
      if (v == null) {
        if (default != null) params[prop.name] = default else if (prop.required) return null
        continue
      }
      when (val c = check(v, prop.schema, "/" + prop.name, e.name)) {
        is Checked.Ok -> params[prop.name] = c.value
        is Checked.Mismatch -> {
          if (default != null) params[prop.name] = default
          else if (prop.required) {
            if (final) report(if (argExpr is Expr.Lit) "parser" else "runtime", if (argExpr is Expr.Lit) "type-mismatch" else "runtime-error", path = "/" + prop.name, message = "${prop.name} does not match its type")
            return null
          }
        }
      }
    }
    val impl = runtime.functions[e.name] ?: return null
    val result = try { impl(params) } catch (t: Throwable) { if (final) report("runtime", "runtime-error", message = "@${e.name} threw: ${t.message}"); return null }
    def.returns?.let { r ->
      if (check(result, r, "", e.name) is Checked.Mismatch) { if (final) report("runtime", "runtime-error", message = "@${e.name} returned the wrong type"); return null }
    }
    return result
  }

  internal fun eval(e: Expr, scope: Map<String, Any?>) = clean(eval(e, scope, false))

  /** The template of `@Each`, in a value position so a component that is dropped leaves the list. */
  internal fun evalTemplate(e: Expr, scope: Map<String, Any?>): Any? = eval(e, scope, true)

  internal fun runtimeError(message: String) = report("runtime", "runtime-error", message = message)
}
