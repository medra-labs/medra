package dev.medra.app.ui.feedback

import dev.medra.app.ui.motion.MedraEase

/** What happens to one letter when a text turns into another: it travels, it goes, or it comes. */
internal enum class GlyphKind { Shared, Leaving, Arriving }

/**
 * One letter of a morph. [oldAt] and [newAt] are where it starts in the old and the new text (-1 when it is not there).
 * [roll] is not zero for a digit that changes: it leaves upward (1) or downward (-1) while the new one comes from the
 * other side, as numbers turn by place value.
 */
internal data class GlyphPlan(val kind: GlyphKind, val oldAt: Int, val newAt: Int, val roll: Int = 0)

private data class Glyph(val text: String, val at: Int)

private fun glyphsOf(text: String): List<Glyph> {
  val out = ArrayList<Glyph>()
  var i = 0
  while (i < text.length) {
    val n = Character.charCount(text.codePointAt(i))
    out += Glyph(text.substring(i, i + n), i)
    i += n
  }
  return out
}

private fun String.isDigit() = length == 1 && this[0] in '0'..'9'

/** The runs of digits of a glyph list, as lists of indices into it. */
private fun digitRuns(glyphs: List<Glyph>): List<List<Int>> {
  val runs = ArrayList<List<Int>>()
  var run = ArrayList<Int>()
  glyphs.forEachIndexed { i, g ->
    if (g.text.isDigit()) run.add(i)
    else if (run.isNotEmpty()) { runs += run; run = ArrayList() }
  }
  if (run.isNotEmpty()) runs += run
  return runs
}

/**
 * How [old] turns into [new] (elastic-ui's TextMorph): the letters both share travel to their new places, like an
 * anagram rearranging, while the rest leave and arrive around them. When both texts hold the same number of numbers,
 * the digits are matched by place value instead, so 24 -> 8 rolls the units and drops the tens.
 */
internal fun morphPlan(old: String, new: String): List<GlyphPlan> {
  val a = glyphsOf(old)
  val b = glyphsOf(new)
  val usedOld = BooleanArray(a.size)
  val usedNew = BooleanArray(b.size)
  val plan = ArrayList<GlyphPlan>()

  val runsA = digitRuns(a)
  val runsB = digitRuns(b)
  if (runsA.isNotEmpty() && runsA.size == runsB.size) {
    for (r in runsA.indices) {
      val ra = runsA[r]
      val rb = runsB[r]
      val before = ra.joinToString("") { a[it].text }.toBigInteger()
      val after = rb.joinToString("") { b[it].text }.toBigInteger()
      val dir = if (after > before) 1 else -1
      for (place in 0 until maxOf(ra.size, rb.size)) {
        val ia = ra.getOrNull(ra.size - 1 - place)
        val ib = rb.getOrNull(rb.size - 1 - place)
        when {
          ia != null && ib != null && a[ia].text == b[ib].text -> {
            plan += GlyphPlan(GlyphKind.Shared, a[ia].at, b[ib].at)
            usedOld[ia] = true
            usedNew[ib] = true
          }
          ia != null && ib != null -> {
            plan += GlyphPlan(GlyphKind.Leaving, a[ia].at, -1, dir)
            plan += GlyphPlan(GlyphKind.Arriving, -1, b[ib].at, dir)
            usedOld[ia] = true
            usedNew[ib] = true
          }
        }
      }
    }
  }

  // The rest by identity: each new letter takes the first unused old one that is the same.
  for (j in b.indices) {
    if (usedNew[j]) continue
    val i = a.indices.firstOrNull { !usedOld[it] && a[it].text == b[j].text }
    if (i != null) {
      plan += GlyphPlan(GlyphKind.Shared, a[i].at, b[j].at)
      usedOld[i] = true
      usedNew[j] = true
    }
  }
  a.forEachIndexed { i, g -> if (!usedOld[i]) plan += GlyphPlan(GlyphKind.Leaving, g.at, -1) }
  b.forEachIndexed { j, g -> if (!usedNew[j]) plan += GlyphPlan(GlyphKind.Arriving, -1, g.at) }
  return plan
}

/** Where a letter is at [progress] of the morph, as how far it has travelled (0..1), how visible it is and its vertical offset in line heights. */
internal data class GlyphFrame(val travel: Float, val alpha: Float, val lift: Float)

/**
 * A shared letter travels over the whole morph. A letter that leaves is gone by half of it, and one that arrives is
 * fully there at the end, having waited for the others to clear room. A rolling digit also moves half a line.
 */
internal fun glyphFrame(kind: GlyphKind, roll: Int, progress: Float): GlyphFrame {
  val p = progress.coerceIn(0f, 1f)
  return when (kind) {
    GlyphKind.Shared -> GlyphFrame(MedraEase.transform(p), 1f, 0f)
    GlyphKind.Leaving -> {
      val gone = (p / 0.5f).coerceIn(0f, 1f)
      GlyphFrame(0f, 1f - gone, -roll * 0.5f * gone)
    }
    GlyphKind.Arriving -> {
      val here = ((p - 0.35f) / 0.65f).coerceIn(0f, 1f)
      GlyphFrame(1f, here, roll * 0.5f * (1f - here))
    }
  }
}
