package dev.openui.lang

/** The built-in functions of language.md, section 3.4, and `@Each` from 3.5. */
internal object Builtins {
  private val names = setOf("Count", "First", "Last", "Sum", "Avg", "Min", "Max", "Filter", "Sort", "Round", "Abs", "Floor", "Ceil", "Each")

  fun isBuiltin(name: String) = name in names

  /** The built-in action steps. Like the functions they need the `@`. */
  fun isStep(name: String) = name == "Set" || name == "Reset" || name == "Run" || name == "ToAssistant" || name == "OpenUrl"

  fun call(name: String, args: List<Expr>, scope: Map<String, Any?>, interp: Interpreter): Any? {
    fun arg(i: Int): Any? = args.getOrNull(i)?.let { interp.eval(it, scope) }
    fun list(i: Int): List<Any?>? = arg(i) as? List<*>
    return when (name) {
      "Count" -> (list(0)?.size ?: 0).toDouble()
      "First" -> list(0)?.firstOrNull()
      "Last" -> list(0)?.lastOrNull()
      "Sum" -> list(0)?.sumOf { Js.toNumber(it) } ?: 0.0
      "Avg" -> list(0)?.takeIf { it.isNotEmpty() }?.let { l -> l.sumOf { Js.toNumber(it) } / l.size } ?: 0.0
      "Min" -> list(0)?.takeIf { it.isNotEmpty() }?.minOf { Js.toNumber(it) } ?: 0.0
      "Max" -> list(0)?.takeIf { it.isNotEmpty() }?.maxOf { Js.toNumber(it) } ?: 0.0
      "Filter" -> filter(list(0), arg(1), arg(2), arg(3), args.size > 2)
      "Sort" -> sort(arg(0), arg(1), arg(2))
      "Round" -> round(Js.toNumber(arg(0)), Js.toNumber(arg(1)).toInt())
      "Abs" -> Math.abs(Js.toNumber(arg(0)))
      "Floor" -> Math.floor(Js.toNumber(arg(0)))
      "Ceil" -> Math.ceil(Js.toNumber(arg(0)))
      "Each" -> each(list(0), arg(1), args.getOrNull(2), scope, interp)
      else -> null
    }
  }

  private fun round(x: Double, decimals: Int): Double {
    val f = Math.pow(10.0, decimals.toDouble())
    return Math.floor(x * f + 0.5) / f
  }

  /** A field of an element, with dot paths. An empty field is the element itself. */
  private fun field(e: Any?, path: String): Any? {
    if (path.isEmpty()) return e
    var cur = e
    for (part in path.split('.')) cur = (cur as? Map<*, *>)?.get(part) ?: return null
    return cur
  }

  private fun filter(items: List<Any?>?, fieldArg: Any?, opArg: Any?, value: Any?, hasOp: Boolean): List<Any?> {
    if (items == null) return emptyList()
    val path = Js.toStr(fieldArg)
    val op = if (opArg == null) "==" else Js.toStr(opArg)
    return items.filter { e ->
      val v = field(e, path)
      when (op) {
        "==" -> Js.looseEquals(v, value)
        "!=" -> !Js.looseEquals(v, value)
        ">" -> Js.toNumber(v) > Js.toNumber(value)
        "<" -> Js.toNumber(v) < Js.toNumber(value)
        ">=" -> Js.toNumber(v) >= Js.toNumber(value)
        "<=" -> Js.toNumber(v) <= Js.toNumber(value)
        "contains" -> Js.toStr(v).contains(Js.toStr(value))
        else -> false
      }
    }
  }

  private fun numeric(v: Any?): Double? =
    when (v) {
      is Double -> v
      is String -> if (v.isBlank()) null else Js.stringToNumberRaw(v).takeIf { !it.isNaN() }
      else -> null
    }

  private fun sort(target: Any?, fieldArg: Any?, direction: Any?): Any? {
    if (target !is List<*>) return target
    val path = Js.toStr(fieldArg)
    val desc = direction == "desc"
    val cmp = Comparator<Any?> { a, b ->
      val x = field(a, path)
      val y = field(b, path)
      val nx = numeric(x)
      val ny = numeric(y)
      val c = if (nx != null && ny != null) nx.compareTo(ny) else Js.localeCompare(Js.toStr(x), Js.toStr(y))
      if (desc) -c else c
    }
    return target.sortedWith(cmp)
  }

  private fun each(items: List<Any?>?, varName: Any?, template: Expr?, scope: Map<String, Any?>, interp: Interpreter): List<Any?> {
    if (items == null || template == null || varName !is String) return emptyList()
    return items.map { element -> interp.evalTemplate(template, scope + (varName to element)) }
      .filter { it !== Unresolved && it !== Dropped }
  }
}
