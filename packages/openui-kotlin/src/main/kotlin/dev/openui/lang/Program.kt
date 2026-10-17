package dev.openui.lang

internal enum class Kind { VALUE, STATE, QUERY, MUTATION }

/** The statements of one program and what can be known without evaluating (language.md, section 2). */
class Program internal constructor(
  internal val statements: List<Statement>,
  val library: Library,
  val incomplete: Boolean,
  /** The text, once prepared, had something in it. With no statement, that is `parse-failed`. */
  internal val hasText: Boolean = true,
) {
  internal val byId: Map<String, Statement> = LinkedHashMap<String, Statement>().also { m -> statements.forEach { m[it.id] = it } }

  internal fun kind(s: Statement): Kind =
    when {
      s.expr is Expr.Call && s.expr.name == "Query" -> Kind.QUERY
      s.expr is Expr.Call && s.expr.name == "Mutation" -> Kind.MUTATION
      s.isState -> Kind.STATE
      else -> Kind.VALUE
    }

  /** The entry statement, and whether it was found by the fallback rule rather than being named `root`. */
  internal class Entry(val statement: Statement, val fallback: Boolean)

  internal val entry: Entry? by lazy {
    val named = byId["root"]
    if (named != null) return@lazy Entry(named, false)
    val rootName = library.root ?: return@lazy null
    val first = byId.values.firstOrNull { kind(it) == Kind.VALUE && it.expr is Expr.Call && it.expr.name == rootName }
    first?.let { Entry(it, true) }
  }

  /** Statements read while evaluating: the entry's, and everything it reaches, plus state, queries and mutations. */
  private val reached: Set<String> by lazy {
    val seen = LinkedHashSet<String>()
    val queue = ArrayDeque<String>()
    fun visit(id: String) { if (seen.add(id)) queue.add(id) }
    entry?.let { visit(it.statement.id) }
    byId.values.filter { kind(it) != Kind.VALUE }.forEach { visit(it.id) }
    while (queue.isNotEmpty()) {
      val s = byId[queue.removeFirst()] ?: continue
      refs(s.expr, emptySet()) { name, scope -> if (name !in scope && name in byId) visit(name) }
    }
    seen
  }

  /** Names used but not defined, among the statements that are read. State and loop variables are never unresolved. */
  val unresolved: Set<String> by lazy {
    val out = linkedSetOf<String>()
    for (id in reached) {
      val s = byId[id] ?: continue
      refs(s.expr, emptySet()) { name, scope -> if (name !in scope && name !in byId) out += name }
    }
    out
  }

  /** Value statements the entry cannot reach. With no entry there are no orphans. */
  val orphans: Set<String> by lazy {
    if (entry == null) return@lazy emptySet<String>()
    byId.values.filter { kind(it) == Kind.VALUE && it.id !in reached }.map { it.id }.toSet()
  }

  /** Every `$name` used or declared, so each can be declared with null. */
  internal val stateNames: Set<String> by lazy {
    val out = linkedSetOf<String>()
    for (s in byId.values) {
      if (s.isState && kind(s) == Kind.VALUE || s.isState && kind(s) == Kind.STATE) out += s.id
      states(s.expr) { out += it }
    }
    out
  }

  /** The names a query's or mutation's expression refers to, leaving out loop variables. */
  internal fun refsOf(e: Expr, onRef: (String) -> Unit) = refs(e, emptySet()) { name, scope -> if (name !in scope) onRef(name) }

  private fun refs(e: Expr, scope: Set<String>, onRef: (String, Set<String>) -> Unit) {
    when (e) {
      is Expr.Ref -> onRef(e.name, scope)
      is Expr.Arr -> e.items.forEach { refs(it, scope, onRef) }
      is Expr.Obj -> e.entries.forEach { refs(it.second, scope, onRef) }
      is Expr.Call -> e.args.forEach { refs(it, scope, onRef) }
      is Expr.Func -> {
        if (e.name == "Each" && e.args.size >= 3) {
          refs(e.args[0], scope, onRef)
          val v = (e.args[1] as? Expr.Lit)?.value as? String
          refs(e.args[2], if (v != null) scope + v else scope, onRef)
        } else e.args.forEach { refs(it, scope, onRef) }
      }
      is Expr.Unary -> refs(e.operand, scope, onRef)
      is Expr.Binary -> { refs(e.left, scope, onRef); refs(e.right, scope, onRef) }
      is Expr.Ternary -> { refs(e.cond, scope, onRef); refs(e.then, scope, onRef); refs(e.otherwise, scope, onRef) }
      is Expr.Member -> refs(e.target, scope, onRef)
      is Expr.Index -> { refs(e.target, scope, onRef); refs(e.index, scope, onRef) }
      is Expr.Assign -> refs(e.value, scope, onRef)
      is Expr.Lit, is Expr.State -> {}
    }
  }

  private fun states(e: Expr, onState: (String) -> Unit) {
    when (e) {
      is Expr.State -> onState(e.name)
      is Expr.Arr -> e.items.forEach { states(it, onState) }
      is Expr.Obj -> e.entries.forEach { states(it.second, onState) }
      is Expr.Call -> e.args.forEach { states(it, onState) }
      is Expr.Func -> e.args.forEach { states(it, onState) }
      is Expr.Unary -> states(e.operand, onState)
      is Expr.Binary -> { states(e.left, onState); states(e.right, onState) }
      is Expr.Ternary -> { states(e.cond, onState); states(e.then, onState); states(e.otherwise, onState) }
      is Expr.Member -> states(e.target, onState)
      is Expr.Index -> { states(e.target, onState); states(e.index, onState) }
      is Expr.Assign -> { onState(e.name); states(e.value, onState) }
      is Expr.Lit, is Expr.Ref -> {}
    }
  }
}
