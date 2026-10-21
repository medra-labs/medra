package dev.medra.app.ui.render

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

// How a piece writes a figure of its own (a goal, where an axis starts, a highlighted value), as the web's PieceView does.
// It follows how the model wrote the value beside it: "1.240 €" and "71,5 kg" group and mark decimals the Spanish way, so
// the goal reads "1.100 €", not "1,100 €". Thousands are always grouped, four digits too ("5.800", not "5800").

/** How a number is written: the mark between thousands and the one before decimals. */
enum class Writing(val group: Char, val decimal: Char) { Spanish('.', ','), English(',', '.') }

private val SPANISH = Regex("\\d\\.\\d{3}(?!\\d)|\\d,\\d{1,2}(?!\\d)")
private val ENGLISH = Regex("\\d,\\d{3}(?!\\d)|\\d\\.\\d{1,2}(?!\\d)")

/** The writing [like] uses, or the language's when it shows none ("2", "9 h"). */
fun writtenAs(like: String, locale: Locale = Locale.getDefault()): Writing =
  when {
    SPANISH.containsMatchIn(like) -> Writing.Spanish
    ENGLISH.containsMatchIn(like) -> Writing.English
    locale.language in setOf("es", "de", "it", "pt", "fr", "nl", "ca", "gl", "eu") -> Writing.Spanish
    else -> Writing.English
  }

/** [n] with at most [decimals] decimals and its thousands grouped, written as [like] is. */
fun writeFigure(n: Double, like: String = "", locale: Locale = Locale.getDefault(), decimals: Int = 2): String {
  val w = writtenAs(like, locale)
  val plain = BigDecimal(n).setScale(decimals, RoundingMode.HALF_UP).stripTrailingZeros().abs().toPlainString()
  val whole = plain.substringBefore('.')
  val part = plain.substringAfter('.', "")
  val grouped = whole.reversed().chunked(3).joinToString(w.group.toString()).reversed()
  return (if (n < 0 && plain.any { it in '1'..'9' }) "-" else "") + grouped + (if (part.isEmpty()) "" else w.decimal + part)
}

/** A figure and its unit ("8 h", "1.100 €"), or the figure alone when there is no unit. */
fun writeWithUnit(n: Double, unit: String, like: String = "", locale: Locale = Locale.getDefault()): String =
  writeFigure(n, like, locale).let { if (unit.isBlank()) it else "$it ${unit.trim()}" }

private val LEADING_FIGURE = Regex("^[^\\d−-]*[-−]?[\\d.,]+\\s*")

/** The unit a stat's value is written with ("6.9 h" gives "h", "9.100 pasos" gives "pasos"), for its goal and its axis. */
fun valueUnit(value: String): String = value.replace(LEADING_FIGURE, "")
