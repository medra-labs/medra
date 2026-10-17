package dev.openui.lang

import java.net.URI

/** The validation rules of language.md, section 5.4: an object such as `{ required: true, email: true, maxLength: 80 }`. */
object Validation {
  private val email = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
  private val floatPrefix = Regex("^\\s*[+-]?(Infinity|\\d+\\.?\\d*([eE][+-]?\\d+)?|\\.\\d+([eE][+-]?\\d+)?)")

  /** The name of the first rule the value fails, or null when it passes every rule. Every rule except `required` skips empty values. */
  fun firstFailure(rules: Map<String, Any?>, value: Any?): String? {
    val empty = isEmpty(value)
    for ((rule, arg) in rules) {
      if (rule == "required") {
        if (Js.truthy(arg) && empty) return rule
        continue
      }
      if (empty) continue
      val ok =
        when (rule) {
          "email" -> !Js.truthy(arg) || (value is String && email.matches(value))
          "url" -> !Js.truthy(arg) || (value is String && isUrl(value))
          "numeric" -> !Js.truthy(arg) || isNumeric(value)
          "minLength" -> length(value) >= Js.toNumber(arg)
          "maxLength" -> length(value) <= Js.toNumber(arg)
          "min" -> Js.toNumber(value) >= Js.toNumber(arg)
          "max" -> Js.toNumber(value) <= Js.toNumber(arg)
          "pattern" -> arg is String && Regex(arg).containsMatchIn(Js.toStr(value))
          else -> true
        }
      if (!ok) return rule
    }
    return null
  }

  fun isValid(rules: Map<String, Any?>, value: Any?) = firstFailure(rules, value) == null

  private fun isEmpty(v: Any?) = v == null || v == "" || (v is List<*> && v.isEmpty()) || (v is Map<*, *> && v.isEmpty())

  private fun length(v: Any?): Double =
    when (v) {
      is String -> v.length.toDouble()
      is List<*> -> v.size.toDouble()
      else -> Js.toStr(v).length.toDouble()
    }

  private fun isUrl(s: String): Boolean =
    try {
      val u = URI(s)
      !u.scheme.isNullOrEmpty() && !u.host.isNullOrEmpty()
    } catch (e: Exception) {
      false
    }

  /** A number that is not NaN, or a string that is not blank and whose ECMAScript `parseFloat` is not NaN. */
  private fun isNumeric(v: Any?): Boolean =
    when (v) {
      is Double -> !v.isNaN()
      is String -> v.isNotBlank() && floatPrefix.containsMatchIn(v)
      else -> false
    }
}
