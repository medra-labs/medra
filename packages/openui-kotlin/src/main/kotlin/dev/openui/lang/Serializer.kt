package dev.openui.lang

/**
 * Writes a rendered tree back to source text (language.md, section 9.2). The entry comes first, then every other
 * named component as its own statement. Props are written by position in schema order. A gap in the middle is
 * `null` and trailing nulls are trimmed. Object keys are written unquoted when they are valid names.
 */
object Serializer {
  fun serialize(root: Component, library: Library): String {
    val statements = LinkedHashMap<String, String>()
    val queue = ArrayDeque<Component>()
    val lines = ArrayList<String>()
    val written = HashSet<String>()

    fun write(c: Component, id: String) {
      if (!written.add(id)) return
      lines += "$id = " + component(c, library, queue)
    }
    write(root, "root")
    while (queue.isNotEmpty()) {
      val c = queue.removeFirst()
      write(c, c.statementId ?: continue)
    }
    statements.clear()
    return lines.joinToString("\n")
  }

  private fun component(c: Component, library: Library, queue: ArrayDeque<Component>): String {
    val def = library.component(c.type)
    val names = def?.props?.map { it.name } ?: c.props.keys.toList()
    val values = names.map { c.props[it] }
    val last = values.indexOfLast { it != null }
    val args = values.take(last + 1).joinToString(", ") { value(it, library, queue) }
    return "${c.type}($args)"
  }

  private fun value(v: Any?, library: Library, queue: ArrayDeque<Component>): String =
    when (v) {
      null -> "null"
      is String -> quote(v)
      is Boolean -> v.toString()
      is Double -> Js.numberToString(v)
      is Binding -> v.name
      is Component -> if (v.statementId != null && v.statementId != "root") { queue.add(v); v.statementId } else component(v, library, queue)
      is List<*> -> "[" + v.joinToString(", ") { value(it, library, queue) } + "]"
      is Map<*, *> -> "{" + v.entries.joinToString(", ") { (k, x) -> key(k.toString()) + ": " + value(x, library, queue) } + "}"
      is ActionValue -> if (v.actions.size == 1) action(v.actions[0]) else "Action([" + v.actions.joinToString(", ") { action(it) } + "])"
      else -> "null"
    }

  private val name = Regex("^[A-Za-z_][A-Za-z0-9_]*$")

  private fun key(k: String) = if (name.matches(k)) k else quote(k)

  private fun quote(s: String): String {
    val sb = StringBuilder("\"")
    for (c in s) when (c) {
      '"' -> sb.append("\\\"")
      '\\' -> sb.append("\\\\")
      '\n' -> sb.append("\\n")
      '\t' -> sb.append("\\t")
      '\r' -> sb.append("\\r")
      else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
    }
    return sb.append('"').toString()
  }

  private fun action(a: ActionCall) = "@${a.name}(" + a.args.joinToString(", ") { print(it) } + ")"

  /** An expression as text. Nested operators are parenthesized so parsing back keeps the grouping. */
  internal fun print(e: Expr): String =
    when (e) {
      is Expr.Lit -> when (val v = e.value) { is String -> quote(v); is Double -> Js.numberToString(v); null -> "null"; else -> v.toString() }
      is Expr.Arr -> "[" + e.items.joinToString(", ") { print(it) } + "]"
      is Expr.Obj -> "{" + e.entries.joinToString(", ") { key(it.first) + ": " + print(it.second) } + "}"
      is Expr.Ref -> e.name
      is Expr.State -> e.name
      is Expr.Call -> "${e.name}(" + e.args.joinToString(", ") { print(it) } + ")"
      is Expr.Func -> "@${e.name}(" + e.args.joinToString(", ") { print(it) } + ")"
      is Expr.Unary -> e.op + paren(e.operand)
      is Expr.Binary -> paren(e.left) + " ${e.op} " + paren(e.right)
      is Expr.Ternary -> paren(e.cond) + " ? " + paren(e.then) + " : " + paren(e.otherwise)
      is Expr.Member -> paren(e.target) + "." + e.field
      is Expr.Index -> paren(e.target) + "[" + print(e.index) + "]"
      is Expr.Assign -> "${e.name} = ${print(e.value)}"
    }

  private fun paren(e: Expr) = if (e is Expr.Binary || e is Expr.Ternary || e is Expr.Unary || e is Expr.Assign) "(" + print(e) + ")" else print(e)
}
