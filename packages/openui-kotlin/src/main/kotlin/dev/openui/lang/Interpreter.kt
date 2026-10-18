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
  private val errors = ArrayList<OpenUiError>()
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
      if (final && program.hasText) { if (program.statements.isEmpty()) errors += OpenUiError("parser", "parse-failed", message = "the response has text but no statements") else fatalNoRoot() }
    } else {
      when (val v = statementValue(entry.statement.id)) {
        is Component -> {
          root = v
          if (entry.fallback && final) errors += noRoot("warning")
        }
        else -> if (final && !mayHoldComponent(entry.statement.expr)) fatalNoRoot()
      }
    }
    return Rendered(root, errors.toList(), program.unresolved + cycleUnresolved, program.orphans, program.incomplete, LinkedHashMap(runtime.state))
  }

  /** A root that follows references to a component call, or that holds one inside an expression, is not a `no-root`: a dropped component already has its own error. */
  private fun mayHoldComponent(start: Expr): Boolean {
    var e = start
    val seen = HashSet<String>()
    while (e is Expr.Ref && seen.add(e.name)) e = program.byId[e.name]?.expr ?: return false
    fun has(x: Expr): Boolean =
      when (x) {
        is Expr.Call -> x.name != "Query" && x.name != "Mutation" && x.name != "Action" || x.args.any(::has)
        is Expr.Func -> x.args.any(::has)
        is Expr.Arr -> x.items.any(::has)
        is Expr.Obj -> x.entries.any { has(it.second) }
        is Expr.Unary -> has(x.operand)
        is Expr.Binary -> has(x.left) || has(x.right)
        is Expr.Ternary -> has(x.cond) || has(x.then) || has(x.otherwise)
        is Expr.Member -> has(x.target)
        is Expr.Index -> has(x.target) || has(x.index)
        is Expr.Assign -> has(x.value)
        else -> false
      }
    return e is Expr.Call && e.name != "Query" && e.name != "Mutation" && e.name != "Action" || has(e)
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
        if (v is Component && v.statementId == null && s.expr is Expr.Call) Component(v.type, v.props, id, v.rendered, v.refs) else v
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
      is Expr.Arr -> ArrayList<Any?>().also { out ->
        for (item in e.items) {
          val v = eval(item, scope, true)
          val gone = v === Unresolved || v === Dropped
          // A name with no statement, or a component that was dropped, leaves the array. A computed element that ends up empty stays as null.
          if (gone && (item is Expr.Ref || item is Expr.Call)) continue
          out += if (gone) null else v
        }
      }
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

  /** True when the value cannot be known by reading: it needs state, an operator, a function or a loop variable. */
  private fun isDynamic(e: Expr, scope: Map<String, Any?>, seen: Set<String> = emptySet()): Boolean =
    when (e) {
      is Expr.Lit -> false
      is Expr.Arr -> e.items.any { isDynamic(it, scope, seen) }
      is Expr.Obj -> e.entries.any { isDynamic(it.second, scope, seen) }
      is Expr.Ref -> when {
        e.name in scope -> true
        e.name in seen -> false
        else -> program.byId[e.name]?.let { s -> program.kind(s).let { it == Kind.QUERY || it == Kind.MUTATION || isDynamic(s.expr, scope, seen + e.name) } } ?: false
      }
      is Expr.Func -> !(e.name !in actionNames && e.name !in library.actions && !Builtins.isBuiltin(e.name) && e.name !in library.functions)
      is Expr.Call -> e.name == "Action" || e.name == "Query" || e.name == "Mutation"
      else -> true
    }

  private fun component(e: Expr.Call, scope: Map<String, Any?>, valuePos: Boolean): Any? {
    val def = library.component(e.name)
    if (def == null) {
      report("parser", "unknown-component", e.name, message = "unknown component ${e.name}", hint = "Available: " + library.components.keys.joinToString(", "))
      return if (valuePos) Dropped else Component(e.name, emptyMap(), null, rendered = false)
    }
    val props = LinkedHashMap<String, Any?>()
    val dynamicProps = HashSet<String>()
    val refs = LinkedHashMap<String, String>()
    var dropComponent = false
    for ((i, prop) in def.props.withIndex()) {
      val argExpr = e.args.getOrNull(i) ?: break
      val path = "/" + prop.name
      if (prop.bindable && argExpr is Expr.State) { props[prop.name] = Binding(argExpr.name); dynamicProps += prop.name; continue }
      if (argExpr is Expr.Arr && (prop.schema["type"] as? JsonPrimitive)?.content == "array") {
        // An array written out is checked item by item, so an item that needs state or a function is left alone.
        val items = prop.schema["items"] as? JsonObject
        val kept = ArrayList<Any?>()
        var index = 0 // error paths keep the original indices
        for (itemExpr in argExpr.items) {
          var v = eval(itemExpr, scope, true)
          val gone = v === Unresolved || v === Dropped
          if (gone && (itemExpr is Expr.Ref || itemExpr is Expr.Call)) continue
          if (gone) v = null
          val i = index++
          if (v == null || items == null || isDynamic(itemExpr, scope)) { noteRefs(itemExpr, prop.name, kept.size, refs); kept += v; continue }
          val c = check(v, items, "$path/$i", e.name)
          if (c !== INVALID) { noteRefs(itemExpr, prop.name, kept.size, refs); kept += c }
        }
        props[prop.name] = kept
        continue
      }
      var value = eval(argExpr, scope, true)
      if (value === Unresolved || value === Dropped) value = null
      literalArr(argExpr)?.items?.forEachIndexed { at, item -> noteRefs(item, prop.name, at, refs) }
      props[prop.name] = value
      // A value that needs state or a function counts as given, even when it ends up empty: it is left out then.
      if (isDynamic(argExpr, scope)) { dynamicProps += prop.name; continue }
      if (value == null) continue
      var next: Any? = check(value, prop.schema, path, e.name)
      if (next === INVALID) next = prop.default?.let { fromJson(it) } ?: if (prop.required) INVALID else ABSENT
      when {
        next === INVALID -> dropComponent = true
        next === ABSENT -> props.remove(prop.name)
        else -> props[prop.name] = next
      }
    }
    if (e.args.size > def.props.size) report("parser", "excess-args", e.name, message = "${e.name} takes ${def.props.size} arguments", hint = library.hint(def))
    // A required prop that is absent or null is filled from its default, or the component is dropped.
    val missing = def.props.filter { it.required && it.name !in dynamicProps && props[it.name] == null }
    var stillMissing = false
    for (p in missing) {
      val d = p.default
      if (d != null) props[p.name] = fromJson(d)
      else {
        report("parser", if (p.name in props) "null-required" else "missing-required", e.name, "/" + p.name, "required field \"/${p.name}\" is missing", library.hint(def))
        stillMissing = true
      }
    }
    if (stillMissing || dropComponent) return Dropped
    return Component(e.name, props, refs = refs)
  }

  /** The array an expression is, written out or named by a statement. */
  private fun literalArr(start: Expr): Expr.Arr? = follow(start) as? Expr.Arr

  private fun follow(start: Expr): Expr {
    var x = start
    val seen = HashSet<String>()
    while (x is Expr.Ref && seen.add(x.name)) x = program.byId[x.name]?.expr ?: return x
    return x
  }

  /** Remembers which `$variable` each entry of an object item is, by `prop/position/key`. */
  private fun noteRefs(item: Expr, prop: String, position: Int, into: MutableMap<String, String>) {
    val obj = follow(item) as? Expr.Obj ?: return
    for ((key, v) in obj.entries) if (v is Expr.State) into["$prop/$position/$key"] = v.name
  }

  private fun fillDefault(prop: PropDef, props: MutableMap<String, Any?>): Boolean {
    val d = prop.default ?: return false
    props[prop.name] = fromJson(d)
    return true
  }

  private object INVALID

  private object ABSENT

  /** The reference's `validateSchemaValue`: a violation is reported, and INVALID tells the caller to resolve it. */
  private fun check(v: Any?, schema: JsonObject, path: String, componentName: String): Any? {
    if (v == null) return v
    val composite = schema.containsKey("\$ref") || schema.containsKey("anyOf") || schema.containsKey("oneOf") || schema.containsKey("allOf")
    if (v is Component) {
      if (composite) return v
      if (schema["type"] is JsonPrimitive || schema.containsKey("enum") || schema.containsKey("const")) {
        report("parser", "type-mismatch", componentName, path, "a component where a plain value is expected")
        return INVALID
      }
      return v
    }
    if (composite) {
      if (!library.isComponentSlot(schema)) return v
      report("parser", "type-mismatch", componentName, path, "expected a component")
      return INVALID
    }
    when ((schema["type"] as? JsonPrimitive)?.content) {
      "object" -> {
        if (v !is Map<*, *>) { report("parser", "type-mismatch", componentName, path, "expected object"); return INVALID }
        val props = schema["properties"] as? JsonObject
        val required = (schema["required"] as? JsonArray)?.map { (it as JsonPrimitive).content } ?: emptyList()
        val out = LinkedHashMap<Any?, Any?>(v)
        var invalid = false
        if (final) for (key in required) {
          if (out[key] == null) {
            val d = (props?.get(key) as? JsonObject)?.get("default")
            if (d != null) out[key] = fromJson(d)
            else { report("parser", if (v.containsKey(key)) "null-required" else "missing-required", componentName, "$path/$key"); invalid = true }
          }
        }
        if (props != null) for ((key, sub) in props) {
          if (!out.containsKey(key)) continue
          var next = check(out[key], sub as? JsonObject ?: continue, "$path/$key", componentName)
          if (next === INVALID) {
            val d = (sub as JsonObject)["default"]
            next = if (d != null) fromJson(d) else if (key in required) INVALID else ABSENT
            if (next === INVALID) { invalid = true; continue }
          }
          if (next === ABSENT) out.remove(key) else out[key] = next
        }
        return if (invalid) INVALID else out
      }
      "array" -> {
        if (v !is List<*>) { report("parser", "type-mismatch", componentName, path, "expected array"); return INVALID }
        val items = schema["items"] as? JsonObject ?: return v
        val kept = ArrayList<Any?>()
        v.forEachIndexed { i, item ->
          val c = check(item, items, "$path/$i", componentName)
          if (c !== INVALID) kept += c
        }
        return kept
      }
    }
    // A scalar or enum leaf. Enum membership waits for the end of the stream: a partial literal may still complete.
    val enumValues = (schema["enum"] as? JsonArray) ?: schema["const"]?.let { JsonArray(listOf(it)) }
    if (enumValues != null) {
      if (!final) return v
      val scalar = v is String || v is Double || v is Boolean
      if (!scalar || enumValues.any { jsonEquals(it, v) }) return v
      report("parser", "type-mismatch", componentName, path, "not one of the allowed values")
      return INVALID
    }
    val expected = (schema["type"] as? JsonPrimitive)?.content
    val ok = when (expected) {
      "string" -> v is String
      "number", "integer" -> v is Double
      "boolean" -> v is Boolean
      else -> true
    }
    if (!ok) { report("parser", "type-mismatch", componentName, path, "expected $expected"); return INVALID }
    return v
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
      val before = errors.size
      val c = check(v, prop.schema, "/" + prop.name, e.name)
      val literal = !isDynamic(argExpr, scope)
      // A literal argument is checked when reading, with the parser's codes. One known only at run time reports `runtime-error`.
      if (!literal && errors.size > before) {
        while (errors.size > before) errors.removeAt(errors.lastIndex)
        if (final) report("runtime", "runtime-error", path = "/" + prop.name, message = "${prop.name} does not match its type")
      }
      if (c !== INVALID) params[prop.name] = c
      else if (default != null) params[prop.name] = default
      else if (prop.required) return null
    }
    val impl = runtime.functions[e.name] ?: return null
    val result = try { impl(params) } catch (t: Throwable) { if (final) report("runtime", "runtime-error", message = "@${e.name} threw: ${t.message}"); return null }
    def.returns?.let { r ->
      if (check(result, r, "", e.name) === INVALID) { if (final) report("runtime", "runtime-error", message = "@${e.name} returned the wrong type"); return null }
    }
    return result
  }

  internal fun eval(e: Expr, scope: Map<String, Any?>) = clean(eval(e, scope, false))

  /** The template of `@Each`, in a value position so a component that is dropped leaves the list. */
  internal fun evalTemplate(e: Expr, scope: Map<String, Any?>): Any? = eval(e, scope, true)

  internal fun runtimeError(message: String) = report("runtime", "runtime-error", message = message)
}
