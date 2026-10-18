package dev.openui.lang

/** A component the model asked for, with its props mapped by name. [statementId] names the statement it was the value of. */
class Component(
  val type: String,
  val props: Map<String, Any?>,
  val statementId: String? = null,
  val rendered: Boolean = true,
  /**
   * Where a `$variable` was written straight into an object of an array prop, such as a form field's `value: $size`,
   * keyed by `prop/index/key`. The value in [props] is the variable's current one; this says which variable it came from,
   * so a host can write the person's change back (language.md, section 5.2 only names whole bindable props).
   */
  val refs: Map<String, String> = emptyMap(),
)

/** A `$variable` passed to a bindable prop: the component shows the value and writes user changes back. */
class Binding(val name: String)

/** One action of an [ActionValue], with its arguments left unevaluated until it runs. */
class ActionCall internal constructor(val name: String, internal val args: List<Expr>, internal val scope: Map<String, Any?>)

/** What an action position holds: every action call evaluates to one of these, whether it is one action or several. */
class ActionValue(val actions: List<ActionCall>)

/** A component or statement that was removed. It leaves an array and gives nothing to a prop. */
internal object Dropped

/** A name with no statement yet. It is null in an expression and renders nothing. */
internal object Unresolved
