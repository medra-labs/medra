package dev.openui.lang

import java.math.BigDecimal
import java.text.Collator
import java.util.Locale

/**
 * The ECMAScript behaviour the spec asks other languages to reproduce (language.md, section 3.1): ToNumber,
 * ToBoolean, IsLooselyEqual, Number::toString and localeCompare. Values are null, Boolean, Double, String,
 * List, Map and the model's own component and action values.
 */
internal object Js {
  private val decimal = Regex("^[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?$")

  /** ToNumber on a string, with NaN kept so loose equality can see it. */
  fun stringToNumberRaw(s: String): Double {
    val t = s.trim { it.isWhitespace() || it == ' ' || it == '﻿' }
    if (t.isEmpty()) return 0.0
    when {
      t.startsWith("0x") || t.startsWith("0X") -> return t.drop(2).toLongOrNull(16)?.toDouble() ?: Double.NaN
      t.startsWith("0o") || t.startsWith("0O") -> return t.drop(2).toLongOrNull(8)?.toDouble() ?: Double.NaN
      t.startsWith("0b") || t.startsWith("0B") -> return t.drop(2).toLongOrNull(2)?.toDouble() ?: Double.NaN
      t == "Infinity" || t == "+Infinity" -> return Double.POSITIVE_INFINITY
      t == "-Infinity" -> return Double.NEGATIVE_INFINITY
    }
    return if (decimal.matches(t)) t.toDouble() else Double.NaN
  }

  /** The spec's `toNumber`: a number is itself, a string is parsed or else 0, true is 1, everything else is 0. */
  fun toNumber(v: Any?): Double =
    when (v) {
      is Double -> if (v.isNaN()) 0.0 else v
      is Boolean -> if (v) 1.0 else 0.0
      is String -> stringToNumberRaw(v).let { if (it.isNaN()) 0.0 else it }
      else -> 0.0
    }

  fun truthy(v: Any?): Boolean =
    when (v) {
      null -> false
      is Boolean -> v
      is Double -> !(v == 0.0 || v.isNaN())
      is String -> v.isNotEmpty()
      else -> true
    }

  /** Number::toString for radix 10. */
  fun numberToString(d: Double): String {
    if (d.isNaN()) return "NaN"
    if (d == 0.0) return "0"
    if (d.isInfinite()) return if (d > 0) "Infinity" else "-Infinity"
    val sign = if (d < 0) "-" else ""
    val bd = BigDecimal(java.lang.Double.toString(Math.abs(d))).stripTrailingZeros()
    val digits = bd.unscaledValue().toString()
    val k = digits.length
    val n = k - bd.scale() // the decimal point sits after n digits
    val body =
      when {
        n in k..21 -> digits + "0".repeat(n - k)
        n in 1..21 -> digits.substring(0, n) + "." + digits.substring(n)
        n in -5..0 -> "0." + "0".repeat(-n) + digits
        else -> {
          val e = n - 1
          val mant = if (k == 1) digits else digits[0] + "." + digits.substring(1)
          mant + "e" + (if (e >= 0) "+" else "-") + Math.abs(e)
        }
      }
    return sign + body
  }

  /** What `+` and string joins make of a value. Null is "". */
  fun toStr(v: Any?): String =
    when (v) {
      null -> ""
      is String -> v
      is Boolean -> v.toString()
      is Double -> numberToString(v)
      is List<*> -> v.joinToString(",") { toStr(it) }
      else -> "[object Object]"
    }

  private fun isObject(v: Any?) = v != null && v !is String && v !is Double && v !is Boolean

  /** IsLooselyEqual. Arrays, objects and components compare by identity with each other. */
  fun looseEquals(a: Any?, b: Any?): Boolean {
    if (a == null || b == null) return a == null && b == null
    if (a is String && b is String) return a == b
    if (a is Double && b is Double) return a == b
    if (a is Boolean && b is Boolean) return a == b
    if (isObject(a) && isObject(b)) return a === b
    if (a is Boolean) return looseEquals(if (a) 1.0 else 0.0, b)
    if (b is Boolean) return looseEquals(a, if (b) 1.0 else 0.0)
    if (a is Double && b is String) return a == stringToNumberRaw(b)
    if (a is String && b is Double) return stringToNumberRaw(a) == b
    if (isObject(a)) return looseEquals(toStr(a), b)
    if (isObject(b)) return looseEquals(a, toStr(b))
    return false
  }

  private val collator: Collator = Collator.getInstance(Locale.ROOT)

  /** localeCompare with no arguments, so "a" sorts before "B". */
  fun localeCompare(a: String, b: String): Int = collator.compare(a, b)
}
