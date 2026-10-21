package dev.medra.app.ui.render

import dev.medra.app.contract.Better
import dev.medra.app.contract.ColumnKind

// How a table and a comparison read the figures in their cells, as packages/contract/src/figures.ts does. The model writes
// cells as text ("4.879 km", "57,9 M km", "800 €"), and the piece finds the number in them to align, draw and colour it.
// FiguresTest runs the same table of cases as the contract (packages/contract/fixtures/figures.json).

private val NUMBER = Regex("[-−+]?\\d(?:[\\d.,]|[ \\u00a0\\u202f](?=\\d{3}(?!\\d)))*")
private val GROUP_SPACE = Regex("[ \\u00a0\\u202f]")
private val GROUPED_WHOLE = Regex("^[-+]?[1-9]\\d{0,2}$")

/** The number a cell holds, read the way people write it in Spanish or English, or null when it holds none. */
fun readFigure(text: String): Double? {
  val m = NUMBER.find(text) ?: return null
  var run = m.value.replace(GROUP_SPACE, "").replace('−', '-').trimEnd('.', ',')
  val dots = run.count { it == '.' }
  val commas = run.count { it == ',' }
  if (dots > 0 && commas > 0) {
    // Both: the one that comes last marks the decimals.
    val decimal = if (run.lastIndexOf('.') > run.lastIndexOf(',')) '.' else ','
    run = run.replace(if (decimal == '.') "," else ".", "").replace(',', '.')
  } else if (dots + commas > 1) {
    run = run.replace(".", "").replace(",", "")
  } else if (dots + commas == 1) {
    val whole = run.substringBefore(if (dots == 1) '.' else ',')
    val part = run.substringAfter(if (dots == 1) '.' else ',')
    // One mark before exactly three digits groups the thousands ("4.879", "1,234"), unless the whole part is a zero.
    run = if (part.length == 3 && GROUPED_WHOLE.matches(whole)) whole + part else "$whole.$part"
  }
  return run.toDoubleOrNull()?.takeIf { it.isFinite() }
}

private val LEAD = Regex("^[~≈<>±]?\\s*[€$£]?\\s*")
private val RANGE = Regex("^[–-]\\s*\\d[\\d.,]*")
// A unit after a figure: up to two short words of letters or symbols ("km", "M km", "mAh", "%", "€", "h/día").
private val UNIT = Regex("^(?:[\\p{L}%°€$£¥/.²³·]+(?: [\\p{L}%°€$£¥/.²³·]+)?)?$")
private const val UNIT_MAX = 8

/** True when a cell reads as a figure: a number, maybe a range, with at most a short unit around it. */
fun isFigure(text: String): Boolean {
  val t = text.trim()
  val rest = t.substring(LEAD.find(t)?.value?.length ?: 0)
  val n = NUMBER.find(rest) ?: return false
  if (n.range.first != 0) return false
  var tail = rest.substring(n.value.length).trim()
  RANGE.find(tail)?.let { tail = tail.substring(it.value.length).trim() }
  return tail.length <= UNIT_MAX && UNIT.matches(tail)
}

/**
 * What each column draws. A kind the model gave wins, except that a bar or a scale needs a figure in every filled cell and
 * becomes text without one. A column with no kind is a number when every filled cell reads as one; the first column is the
 * row's name and stays text.
 */
fun columnKinds(columns: Int, rows: List<List<String>>, kinds: List<ColumnKind>?): List<ColumnKind> =
  List(columns) { j ->
    val cells = rows.map { it.getOrNull(j) ?: "" }.filter { it.isNotBlank() }
    when (val given = kinds?.getOrNull(j)) {
      ColumnKind.Bar, ColumnKind.More, ColumnKind.Less -> if (cells.isNotEmpty() && cells.all { readFigure(it) != null }) given else ColumnKind.Text
      null -> if (j > 0 && cells.isNotEmpty() && cells.all(::isFigure)) ColumnKind.Number else ColumnKind.Text
      else -> given
    }
  }

/** How long each bar of a column is, from 0 to 1 of the largest. Null where a cell has no figure. */
fun barShares(cells: List<String>): List<Double?> {
  val values = cells.map(::readFigure)
  val max = values.maxOfOrNull { Math.abs(it ?: 0.0) } ?: 0.0
  return values.map { v -> v?.let { if (max > 0) Math.abs(it) / max else 0.0 } }
}

/** Where each cell of a scale column sits from worse (0) to better (1). Null where a cell has no figure, and everywhere when all are equal. */
fun scaleShares(cells: List<String>, better: Better): List<Double?> {
  val values = cells.map(::readFigure)
  val known = values.filterNotNull()
  val lo = known.minOrNull() ?: 0.0
  val hi = known.maxOrNull() ?: 0.0
  return values.map { v ->
    if (v == null || hi <= lo) null
    else ((v - lo) / (hi - lo)).let { if (better == Better.More) it else 1 - it }
  }
}

/** One bar of a comparison: its length over the largest, and where it sits from worse (0) to better (1). */
data class CompareBar(val width: Double, val score: Double)

/**
 * A row of a comparison as bars. The best is 1, and the others step down by how far they fall behind it: at [floor] of the
 * best or less they are at 0. Null when a value has no figure, so the row stays words.
 */
fun compareBars(values: List<String>, better: Better, floor: Double): List<CompareBar>? {
  val figures = values.map(::readFigure)
  if (figures.size < 2 || figures.any { it == null || it < 0 }) return null
  val vs = figures.map { it!! }
  val max = vs.max()
  val min = vs.min()
  if (max <= 0) return null
  return vs.map { v ->
    val ratio = if (better == Better.More) v / max else if (v == 0.0) 1.0 else min / v
    val score = if (floor >= 1) (if (ratio >= 1) 1.0 else 0.0) else ((ratio - floor) / (1 - floor)).coerceIn(0.0, 1.0)
    CompareBar(v / max, score)
  }
}

/** The kind a table column draws from: a scale's direction, or null for a column that is not a scale. */
fun ColumnKind.better(): Better? = when (this) {
  ColumnKind.More -> Better.More
  ColumnKind.Less -> Better.Less
  else -> null
}

// What may come between a value's figure and the words that go with it: ", ", "; ", " (", " · ", " — ", " - ".
private val NOTE = Regex(",\\s|;\\s?|\\s\\(|\\s[·—–-]\\s")
private val UNIT_MARKS = Regex("[~≈<>±–\\-\\s]")

/** A value that starts with a figure: the figure, and the words after it. */
data class LeadFigure(val figure: String, val note: String)

/** A value that starts with a figure, split into the figure and the words after it, or null when it does not start with one. */
fun leadFigure(text: String): LeadFigure? {
  val t = text.trim()
  if (isFigure(t)) return LeadFigure(t, "")
  val m = NOTE.find(t) ?: return null
  val figure = t.substring(0, m.range.first).trim()
  if (!isFigure(figure)) return null
  val note = t.substring(m.range.last + 1).trim()
  return LeadFigure(figure, if ("(" in m.value) note.removeSuffix(")") else note)
}

/** The unit around a figure ("mAh", "€", "M km"), lower-cased and without spaces; empty when it has none. */
private fun unitOf(figure: String): String = figure.replace(NUMBER, "").replace(UNIT_MARKS, "").lowercase()

/** A comparison row drawn as bars: which way is better, each value's figure and the words that went after it. */
data class FigureRow(val better: Better, val figures: List<String>, val notes: List<String>)

/**
 * Whether a row of a comparison draws bars, and which way is better, as compareRow in packages/contract/src/figures.ts.
 * Every value has to start with a figure, all in one unit; words after it ("3.349 mAh, carga lenta") stay beside the bar
 * as its note. The direction is `better` when the model gave it, or else read from `best`: a winner holding the most
 * means more is better, the least means less. Null when the row is words.
 */
fun compareRow(values: List<String>, best: Int?, better: Better?): FigureRow? {
  val lead = values.map(::leadFigure)
  if (lead.size < 2 || lead.any { it == null }) return null
  val split = lead.map { it!! }
  if (split.map { unitOf(it.figure) }.filter { it.isNotEmpty() }.toSet().size > 1) return null
  val direction = better ?: run {
    val vs = split.map { readFigure(it.figure)!! }
    val winner = best?.let { vs.getOrNull(it) } ?: return null
    val others = vs.filterIndexed { i, _ -> i != best }
    when {
      others.all { winner > it } -> Better.More
      others.all { winner < it } -> Better.Less
      else -> return null
    }
  }
  return FigureRow(direction, split.map { it.figure }, split.map { it.note })
}
