package dev.openui.lang

/** The expressions of the language (language.md, section 1.6). */
internal sealed interface Expr {
  data class Lit(val value: Any?) : Expr

  data class Arr(val items: List<Expr>) : Expr

  data class Obj(val entries: List<Pair<String, Expr>>) : Expr

  /** A bare name: a statement, or a loop variable of `@Each`. Case does not matter here. */
  data class Ref(val name: String) : Expr

  /** A state variable, `$name`, with the `$`. */
  data class State(val name: String) : Expr

  /** `Name(...)` for a component, `Action`, `Query` or `Mutation`. */
  data class Call(val name: String, val args: List<Expr>) : Expr

  /** `@name(...)`: a built-in, a custom function or an action. */
  data class Func(val name: String, val args: List<Expr>) : Expr

  data class Unary(val op: String, val operand: Expr) : Expr

  data class Binary(val op: String, val left: Expr, val right: Expr) : Expr

  data class Ternary(val cond: Expr, val then: Expr, val otherwise: Expr) : Expr

  data class Member(val target: Expr, val field: String) : Expr

  data class Index(val target: Expr, val index: Expr) : Expr

  /** `$name = expression` inside an expression: a two-way binding assignment. */
  data class Assign(val name: String, val value: Expr) : Expr
}

/** `name = expression`. [text] is the statement as written, for merging edits. */
internal class Statement(
  val id: String,
  val expr: Expr,
  val text: String,
  /** The text needed closing brackets or a closing quote to parse. */
  val closedImplicitly: Boolean,
) {
  val isState get() = id.startsWith("$")
}
