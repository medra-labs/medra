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

  fun push(chunk: String) = parser.push(chunk)

  /** The stream ended: the program is complete and its queries run. */
  fun end() {
    parser.end()
    val p = program
    val r = Interpreter(p, runtime, true)
    r.render()
    for (s in p.byId.values) if (p.kind(s) == Kind.STATE && s.id !in defaults) defaults[s.id] = runtime.state[s.id]
    runQueries(p, force = true)
  }

  fun render(): Rendered = Interpreter(program, runtime, parser.isEnded).render()

  fun summary(): Summary = program.summary(runtime, parser.isEnded)

  // ── what the person does ───────────────────────────────────────────────

  /** A tap on a component, named by its statement. Its action runs, one after another. */
  fun click(statementId: String) {
    val p = program
    val root = render().root ?: return
    val path = pathTo(root, statementId) ?: return
    val action = path.last().props["action"] as? ActionValue ?: return
    run(p, action, formOf(path))
  }

  /** Typing into an input, named by its statement: a bound `$variable` takes the text, and the field is kept. */
  fun type(statementId: String, text: String) {
    val p = program
    val root = render().root ?: return
    val path = pathTo(root, statementId) ?: return
    val node = path.last()
    val binding = node.props["value"] as? Binding
    if (binding != null) runtime.state[binding.name] = text
    val name = node.props["name"] as? String ?: statementId
    val form = formOf(path.dropLast(1) + node)
    fields.getOrPut(form) { LinkedHashMap() }[name] = linkedMapOf("value" to text, "componentType" to node.type.lowercase())
    refreshQueries(p)
  }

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

  private fun find(root: Component?, id: String): Component? = pathTo(root ?: return null, id)?.last()

  private fun pathTo(node: Component, id: String): List<Component>? {
    if (node.statementId == id) return listOf(node)
    fun children(v: Any?): List<Component> = when (v) { is Component -> listOf(v); is List<*> -> v.flatMap(::children); else -> emptyList() }
    for (c in node.props.values.flatMap(::children)) pathTo(c, id)?.let { return listOf(node) + it }
    return null
  }
}
