package dev.openui.lang

/** What the host receives when an action reaches it (language.md, section 6.3). */
data class HostEvent(
  val type: String,
  val humanFriendlyMessage: String,
  val params: Map<String, Any?>? = null,
  val formName: String? = null,
  val formState: Map<String, Any?> = emptyMap(),
)

/** A tool call a session made, in order. */
data class ToolCall(val tool: String, val args: Map<String, Any?>)

/**
 * A program on screen: its state, its queries and mutations, the form fields and the events it sends the host.
 * Feed it chunks, end the stream, then [click] and [type] as the person does. Everything the spec says about
 * running actions lives here (language.md, sections 5 and 6).
 */
class Session(
  val library: Library,
  val runtime: Runtime = Runtime(),
  /** Component types that give a form name to their subtree. */
  private val formTypes: Set<String> = setOf("Form"),
  private val onEvent: (HostEvent) -> Unit = {},
) {
  private val parser = OpenUiParser(library)
  private val defaults = LinkedHashMap<String, Any?>()
  private val lastQueryArgs = HashMap<String, Map<String, Any?>?>()

  /** Form fields: by form name, or under null for the page, each as `{ value, componentType }`. */
  private val fields = LinkedHashMap<String?, LinkedHashMap<String, Any?>>()

  val events = ArrayList<HostEvent>()
  val toolCalls = ArrayList<ToolCall>()
  val toolErrors = ArrayList<OpenUiError>()

  val program: Program get() = parser.program()

  /**
   * Called after the person's action or typing changed state, so the host can read the page again. It runs once per
   * tap, not once per action in it. A host that keeps one session per screen sets it once.
   */
  var onChange: (() -> Unit)? = null

  /** The state store, `$name` to value, as it is now. */
  val state: Map<String, Any?> get() = runtime.state

  fun push(chunk: String) = parser.push(chunk)

  /** The stream ended: the program is complete and its queries run. */
  fun end() {
    parser.end()
    val p = program
    val r = Interpreter(p, runtime, true)
    r.render()
    // A default is what the declaration says, not what the store holds: a runtime that was kept from an earlier
    // version of the page already has the person's values, and a reset must go back past them.
    val declared = Interpreter(p, Runtime(), true)
    for (s in p.byId.values) if (p.kind(s) == Kind.STATE && s.id !in defaults) defaults[s.id] = declared.eval(s.expr, emptyMap())
    runQueries(p, force = true)
  }

  fun render(): Rendered = Interpreter(program, runtime, parser.isEnded).render()

  fun summary(): Summary = program.summary(runtime, parser.isEnded)

  // ── what the person does ───────────────────────────────────────────────

  /**
   * A tap on a component. The address is its statement, or a path from [Address] for a component written inline.
   * Its action runs, one after another.
   */
  fun click(address: String) {
    val p = program
    val root = render().root ?: return
    val path = pathTo(root, address) ?: return
    val action = path.last().props["action"] as? ActionValue ?: return
    val before = LinkedHashMap(runtime.state)
    run(p, action, formOf(path))
    changed(before)
  }

  /**
   * A click on an item of a component that carries an action of its own, such as a carousel card: the action under
   * `action` in the item at [index] of the list in [prop] of the component at [address]. Nothing happens when it has none.
   */
  fun clickItem(address: String, prop: String, index: Int) {
    val p = program
    val root = render().root ?: return
    val path = pathTo(root, address) ?: return
    val item = (path.last().props[prop] as? List<*>)?.getOrNull(index) as? Map<*, *> ?: return
    val action = item["action"] as? ActionValue ?: return
    val before = LinkedHashMap(runtime.state)
    run(p, action, formOf(path))
    changed(before)
  }

  /** Typing into an input, named by its address: a bound `$variable` takes the text, and the field is kept. */
  fun type(address: String, text: String) {
    val p = program
    val root = render().root ?: return
    val path = pathTo(root, address) ?: return
    val node = path.last()
    val binding = node.props["value"] as? Binding
    val before = LinkedHashMap(runtime.state)
    if (binding != null) runtime.state[binding.name] = text
    val name = node.props["name"] as? String ?: address
    val form = formOf(path.dropLast(1) + node)
    fields.getOrPut(form) { LinkedHashMap() }[name] = linkedMapOf("value" to text, "componentType" to node.type.lowercase())
    refreshQueries(p)
    changed(before)
  }

  /**
   * The person changed a value of a component that shows one: a pick, a tick, a slider. [key] is the prop, or the
   * `prop/index/key` of a field written in an object. It is written to the `$variable` the program bound there, and
   * false comes back when none was, so the host can fall back to telling the assistant.
   */
  fun write(address: String, key: String, value: Any?): Boolean {
    val name = variableOf(address, key) ?: return false
    val before = LinkedHashMap(runtime.state)
    runtime.state[name] = value
    refreshQueries(program)
    changed(before)
    return true
  }

  /**
   * Sets a state variable by its name (`mood` or `$mood`), as a host that is not a component does: a free-form part of the
   * page that the person changed. Only a variable the program declares can be set; false, with nothing done, otherwise.
   */
  fun set(name: String, value: Any?): Boolean {
    val key = if (name.startsWith("$")) name else "$$name"
    if (key !in program.stateNames) return false
    val before = LinkedHashMap(runtime.state)
    runtime.state[key] = value
    refreshQueries(program)
    changed(before)
    return true
  }

  /** Whether [key] of the component at [address] is bound to a `$variable`. */
  fun binds(address: String, key: String): Boolean = variableOf(address, key) != null

  private fun variableOf(address: String, key: String): String? {
    val root = render().root ?: return null
    val node = pathTo(root, address)?.last() ?: return null
    return (node.props[key] as? Binding)?.name ?: node.refs[key]
  }

  private fun changed(before: Map<String, Any?>) { if (runtime.state != before) onChange?.invoke() }

  // ── running actions ────────────────────────────────────────────────────

  private fun run(p: Program, action: ActionValue, form: String?) {
    for (call in action.actions) {
      if (!runOne(p, call, form)) return
    }
  }

  /** The name of the nearest form around the last component of the path, if there is one. */
  private fun formOf(path: List<Component>): String? = path.dropLast(1).lastOrNull { it.type in formTypes }?.props?.get("name") as? String

  /** Returns false when the rest of the plan must not run: a failed mutation stops it. */
  private fun runOne(p: Program, call: ActionCall, form: String?): Boolean {
    val interp = Interpreter(p, runtime, true)
    fun arg(i: Int): Any? = call.args.getOrNull(i)?.let { interp.eval(it, call.scope) }
    when (call.name) {
      "Set" -> {
        val target = (call.args.getOrNull(0) as? Expr.State)?.name ?: return true
        runtime.state[target] = arg(1)
        refreshQueries(p)
      }
      "Reset" -> {
        for (t in call.args) if (t is Expr.State) runtime.state[t.name] = defaults[t.name]
        refreshQueries(p)
      }
      "Run" -> {
        val id = (call.args.getOrNull(0) as? Expr.Ref)?.name ?: return true
        val s = p.byId[id] ?: return true
        return when (p.kind(s)) {
          Kind.MUTATION -> runMutation(p, s)
          Kind.QUERY -> { runQuery(p, s); true }
          else -> true
        }
      }
      "ToAssistant" -> {
        val params = if (call.args.size > 1) mapOf<String, Any?>("context" to arg(1)) else null
        emit(HostEvent("continue_conversation", Js.toStr(arg(0)), params, form, formState(form)))
      }
      "OpenUrl" -> emit(HostEvent("open_url", "", mapOf("url" to arg(0)), form, formState(form)))
      else -> {
        val def = library.actions[call.name] ?: return true
        val params = LinkedHashMap<String, Any?>()
        for ((i, prop) in def.props.withIndex()) {
          val v = arg(i)
          if (v == null && prop.required) return true
          if (v != null) params[prop.name] = v
        }
        emit(HostEvent(call.name, "", params, form, formState(form)))
      }
    }
    return true
  }

  private fun emit(e: HostEvent) { events += e; onEvent(e) }

  /**
   * The state sent with an event. Inside a form it holds that form's fields under the form's name. Outside a form
   * it holds the page's `$variables` with their plain values and the page-level fields.
   */
  private fun formState(form: String?): Map<String, Any?> {
    val out = LinkedHashMap<String, Any?>()
    if (form != null) {
      out[form] = LinkedHashMap(fields[form] ?: emptyMap())
      return out
    }
    for ((k, v) in runtime.state) if (k.startsWith("$")) out[k] = v
    fields[null]?.let { out.putAll(it) }
    return out
  }

  // ── queries and mutations ──────────────────────────────────────────────

  private fun callTool(name: String, args: Map<String, Any?>, statementId: String): ToolResult {
    val tools = runtime.tools
    val result = tools?.call(name, args)
    // A tool that does not exist is not called: it fails the query or mutation without a call.
    if (result != null) toolCalls += ToolCall(name, args)
    if (result == null) {
      toolErrors += OpenUiError("query", "tool-not-found", statementId, message = "no tool named $name", toolName = name)
      return ToolResult.Failed("tool-not-found", "no tool named $name")
    }
    if (result is ToolResult.Failed) toolErrors += OpenUiError("query", result.code, statementId, message = result.message, toolName = name)
    return result
  }

  private fun toolName(p: Program, s: Statement): Pair<String, Map<String, Any?>>? {
    val call = s.expr as? Expr.Call ?: return null
    val interp = Interpreter(p, runtime, true)
    val name = call.args.getOrNull(0)?.let { interp.eval(it, emptyMap()) } as? String ?: return null
    @Suppress("UNCHECKED_CAST")
    val args = (call.args.getOrNull(1)?.let { interp.eval(it, emptyMap()) } as? Map<String, Any?>) ?: emptyMap()
    return name to args
  }

  private fun runQueries(p: Program, force: Boolean) {
    for (s in p.byId.values) if (p.kind(s) == Kind.QUERY) {
      val (_, args) = toolName(p, s) ?: continue
      if (force || args != lastQueryArgs[s.id]) runQuery(p, s)
    }
  }

  /** A query runs again when a `$variable` written literally in its arguments changes. */
  private fun refreshQueries(p: Program) {
    for (s in p.byId.values) if (p.kind(s) == Kind.QUERY && usesStateLiterally(s)) {
      val (_, args) = toolName(p, s) ?: continue
      if (args != lastQueryArgs[s.id]) runQuery(p, s)
    }
  }

  private fun usesStateLiterally(s: Statement): Boolean {
    val args = (s.expr as? Expr.Call)?.args?.getOrNull(1) ?: return false
    fun has(e: Expr): Boolean =
      when (e) {
        is Expr.State -> true
        is Expr.Obj -> e.entries.any { has(it.second) }
        is Expr.Arr -> e.items.any(::has)
        is Expr.Binary -> has(e.left) || has(e.right)
        is Expr.Unary -> has(e.operand)
        is Expr.Ternary -> has(e.cond) || has(e.then) || has(e.otherwise)
        is Expr.Member -> has(e.target)
        is Expr.Index -> has(e.target) || has(e.index)
        else -> false
      }
    return has(args)
  }

  private fun runQuery(p: Program, s: Statement) {
    val (tool, args) = toolName(p, s) ?: return
    lastQueryArgs[s.id] = args
    val r = callTool(tool, args, s.id)
    if (r is ToolResult.Ok) runtime.queryResults[s.id] = r.value
  }

  private fun runMutation(p: Program, s: Statement): Boolean {
    if (runtime.mutations[s.id]?.status == "loading") return false
    val (tool, args) = toolName(p, s) ?: return false
    runtime.mutations[s.id] = MutationState("loading")
    return when (val r = callTool(tool, args, s.id)) {
      is ToolResult.Ok -> { runtime.mutations[s.id] = MutationState("success", r.value); true }
      is ToolResult.Failed -> { runtime.mutations[s.id] = MutationState("error", null, r.message); false }
    }
  }

  // ── the rendered tree ──────────────────────────────────────────────────

  private fun pathTo(node: Component, address: String): List<Component>? {
    if (Address.isPath(address)) return Address.walk(node, address)
    if (node.statementId == address) return listOf(node)
    fun children(v: Any?): List<Component> = when (v) { is Component -> listOf(v); is List<*> -> v.flatMap(::children); else -> emptyList() }
    for (c in node.props.values.flatMap(::children)) pathTo(c, address)?.let { return listOf(node) + it }
    return null
  }
}

/**
 * Names a component that is not the value of a statement, so a host can still tell the session which one was tapped
 * or changed: the path from the root through the props that hold components, `~/children/2/children/0`. A component that
 * is a statement is named by the statement instead, which keeps its name when the page above it changes.
 */
object Address {
  const val ROOT = "~"

  fun isPath(address: String) = address == ROOT || address.startsWith("$ROOT/")

  /** The address of the component in [prop] of the one at [parent], at [index] when the prop is a list. */
  fun child(parent: String, prop: String, index: Int? = null) = "$parent/$prop" + (if (index != null) "/$index" else "")

  /** The components from [root] down to the one the path names, or null when the page no longer has it. */
  fun walk(root: Component, address: String): List<Component>? {
    val tokens = address.removePrefix(ROOT).split('/').filter { it.isNotEmpty() }
    val out = arrayListOf(root)
    var i = 0
    while (i < tokens.size) {
      var value: Any? = out.last().props[tokens[i++]]
      while (value is List<*> && i < tokens.size) value = value.getOrNull(tokens[i++].toIntOrNull() ?: return null)
      out += value as? Component ?: return null
    }
    return out
  }
}
