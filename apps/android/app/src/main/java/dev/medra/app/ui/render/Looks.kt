package dev.medra.app.ui.render

import dev.medra.app.contract.Better
import dev.medra.app.contract.CalloutVariant
import dev.medra.app.contract.Emphasis
import dev.medra.app.contract.MetricVariant
import dev.medra.app.contract.Piece
import dev.medra.app.contract.PieceSize
import dev.medra.app.contract.RowLead
import dev.medra.app.contract.StatVariant
import dev.medra.app.contract.Tone

// The variants a piece takes and what it falls back to when the model names none, as packages/contract/src/looks.ts decides
// them. LooksTest runs the contract's own cases (packages/contract/fixtures/looks.json), so the phone draws a piece in the
// look the web does. Each default is the look the piece had before it had variants, so an old call draws as it did.

/** A piece's look: the value of each shared axis it takes, or null for an axis it does not take. */
data class Look(
  val emphasis: Emphasis? = null,
  val size: PieceSize? = null,
  val tone: Tone? = null,
  /** The piece's own variant: a [CalloutVariant], [StatVariant] or [MetricVariant]. */
  val variant: Enum<*>? = null,
  val lead: RowLead? = null,
) {
  /** The axes it takes, by the contract's names, as the fixture writes them. */
  fun names(): Map<String, String> =
    listOf("emphasis" to emphasis, "size" to size, "tone" to tone, "variant" to variant, "lead" to lead).mapNotNull { (k, v) -> v?.let { k to it.name.lowercase() } }.toMap()
}

/** The defaults, one row per piece that takes a shared axis (LOOKS in the contract). A piece not here takes none. */
object Looks {
  val row = Look(Emphasis.Ghost, PieceSize.Md, Tone.Neutral, lead = RowLead.Picture)
  val callout = Look(Emphasis.Soft, PieceSize.Md, Tone.Neutral, CalloutVariant.Title)
  /** A stat is a bullet bar when it has a goal; statMeasure falls back from there to what the stat can draw. */
  val stat = Look(Emphasis.Ghost, PieceSize.Md, variant = StatVariant.Bar)
  val metric = Look(Emphasis.Soft, PieceSize.Md, variant = MetricVariant.Bars)
  /** A carousel with no variant keeps its plain drawing, so it has no default variant. */
  val carousel = Look(size = PieceSize.Md)
}

/** The look of a piece: the variants it was given, and the table's default for each one it was not. */
fun pieceLook(piece: Piece): Look =
  when (piece) {
    is Piece.Row -> Looks.row.let { Look(piece.emphasis ?: it.emphasis, piece.size ?: it.size, piece.tone ?: it.tone, lead = piece.lead ?: it.lead) }
    is Piece.Callout -> Looks.callout.let { Look(piece.emphasis ?: it.emphasis, piece.size ?: it.size, piece.tone ?: it.tone, piece.variant ?: it.variant) }
    is Piece.Stat -> Looks.stat.let { Look(piece.emphasis ?: it.emphasis, piece.size ?: it.size, variant = piece.variant ?: it.variant) }
    is Piece.Metric -> Looks.metric.let { Look(piece.emphasis ?: it.emphasis, piece.size ?: it.size, variant = piece.variant ?: it.variant) }
    is Piece.Carousel -> Look(size = piece.size ?: Looks.carousel.size)
    else -> Look()
  }

/**
 * How a stat reads (STAT_LOOK in the contract). A bare number says little, so the piece draws it against a goal (a bullet
 * bar) or its history (a sparkline); a ring is kept for a share of a whole. Colour says whether something is good, which
 * comes from `better`, never from the direction alone.
 */
object StatLook {
  /** Where a change the wrong way and one the right way sit on the worse-to-better scale. */
  const val OFF_TRACK = 0.0
  const val ON_TRACK = 1.0
  /** The bar runs this far past the larger of the value and the goal, so the goal mark never sits at the very end. */
  const val HEADROOM = 1.2
  /** The fair band: from this share of the goal up to it when more is better, from the goal up to the goal over it when less is. */
  const val FAIR = 0.75
  const val BAD = 0.0
  const val FAIR_SCORE = 0.5
  const val GOOD = 1.0
  /** A sparkline starts at zero unless its values would then move less than this share of its height. */
  const val ZERO_MIN_SPAN = 0.25
  /** A change from first to last smaller than this share of the sparkline's height reads as steady. */
  const val STEADY = 0.05
}

/** The looks a stat can take, richest first. A stat that cannot draw the one it was given takes the next one it can. */
val STAT_VARIANTS = listOf(StatVariant.Ring, StatVariant.Bar, StatVariant.Trend, StatVariant.Plain)

/** The span a sparkline is drawn over. [zero] is true when zero is on it; when it is not, the piece says where it starts. */
data class TrendScale(val lo: Double, val hi: Double, val zero: Boolean)

enum class Direction { Up, Down, Steady }

data class StatTrend(
  val scale: TrendScale,
  /** Each value's height from 0 (lo) to 1 (hi). */
  val points: List<Double>,
  val direction: Direction,
  val first: Double,
  val last: Double,
  val min: Double,
  val max: Double,
  /** Where the direction sits on the worse-to-better scale, when the stat says which way is better. */
  val score: Double?,
)

/** A bar's background band, ending at [to] on the span of the share, with its place on the scale. */
data class Band(val to: Double, val score: Double)

data class StatMeasure(
  /** What the stat draws, after falling back from the look it was given to one it can draw. */
  val variant: StatVariant,
  /** A bar: the value over the bar's whole range. A ring: the share of the whole. */
  val share: Double? = null,
  /** Where the goal sits, on the same span as share. */
  val goalAt: Double? = null,
  val bands: List<Band>? = null,
  /** Where the value sits from worse (0) to better (1) against its goal: the score of the band it ends in. */
  val score: Double? = null,
  /** Where the change sits on that scale, when the stat says which way is better. */
  val deltaScore: Double? = null,
  val trend: StatTrend? = null,
)

/** What stats drawn together share: one look, and for sparklines in one unit, one scale. */
data class StatShared(val variant: StatVariant, val scale: TrendScale? = null)

private fun clamp(x: Double) = x.coerceIn(0.0, 1.0)

private class Whole(val share: Double, val whole: Double)

/** A ring is for a share of a whole: a value in % or a bare figure from 0 to 1. */
private fun wholeShare(value: String, figure: Double?): Whole? {
  if (figure == null) return null
  if ('%' in value) return Whole(clamp(figure / 100), 100.0)
  if (unitOf(value) == "" && figure in 0.0..1.0) return Whole(figure, 1.0)
  return null
}

/** The span sparklines are drawn over: from zero, unless the values would then barely move, and then from their lowest. */
fun trendScale(series: List<List<Double>>): TrendScale {
  val all = series.flatten()
  val min = all.min()
  val max = all.max()
  if (min < 0) return TrendScale(min, maxOf(max, 0.0), true)
  if (max == min || (max - min) / max >= StatLook.ZERO_MIN_SPAN) return TrendScale(0.0, max, true)
  return TrendScale(min, max, false)
}

private fun trendOf(values: List<Double>, better: Better?, scale: TrendScale): StatTrend {
  val span = scale.hi - scale.lo
  val first = values.first()
  val last = values.last()
  val change = last - first
  val direction = if (span == 0.0 || Math.abs(change) / span < StatLook.STEADY) Direction.Steady else if (change > 0) Direction.Up else Direction.Down
  val score = if (better == null || direction == Direction.Steady) null else if ((direction == Direction.Up) == (better == Better.More)) StatLook.ON_TRACK else StatLook.OFF_TRACK
  return StatTrend(scale, values.map { if (span == 0.0) 0.5 else clamp((it - scale.lo) / span) }, direction, first, last, values.min(), values.max(), score)
}

/**
 * How a stat is drawn. The look comes from what it shares with the stats drawn beside it, then its own variant, then the
 * table's default, and falls back along [STAT_VARIANTS]: a ring needs a share of a whole, a bar a goal, a trend a history.
 */
fun statMeasure(stat: Piece.Stat, shared: StatShared? = null): StatMeasure {
  val value = readFigure(stat.value)
  val better = stat.better ?: Better.More
  val whole = wholeShare(stat.value, value)
  val can = mapOf(
    StatVariant.Ring to (whole != null),
    StatVariant.Bar to (value != null && stat.goal != null),
    StatVariant.Trend to ((stat.values?.size ?: 0) >= 2),
    StatVariant.Plain to true,
  )
  val asked = shared?.variant ?: stat.variant ?: (Looks.stat.variant as StatVariant)
  val variant = STAT_VARIANTS.drop(STAT_VARIANTS.indexOf(asked)).first { can[it] == true }

  val delta = stat.delta?.let(::readFigure)
  val deltaScore = if (stat.better != null && delta != null && delta != 0.0) (if ((delta > 0) == (stat.better == Better.More)) StatLook.ON_TRACK else StatLook.OFF_TRACK) else null
  // The measure takes the colour of the band it ends in, so the bar and its goal say the same thing.
  fun against(v: Double, goal: Double): Double {
    val r = v / goal
    return if (better == Better.More) (if (r >= 1) StatLook.GOOD else if (r >= StatLook.FAIR) StatLook.FAIR_SCORE else StatLook.BAD)
    else if (r <= 1) StatLook.GOOD else if (r <= 1 / StatLook.FAIR) StatLook.FAIR_SCORE else StatLook.BAD
  }
  return when (variant) {
    StatVariant.Ring -> {
      val goal = stat.goal
      StatMeasure(variant, share = whole!!.share, goalAt = goal?.let { clamp(it / whole.whole) }, score = goal?.let { against(value!!, it) }, deltaScore = deltaScore)
    }
    StatVariant.Bar -> {
      val goal = stat.goal!!
      val range = maxOf(value!!, goal) * StatLook.HEADROOM
      val edges =
        if (better == Better.More) listOf(Band(goal * StatLook.FAIR / range, StatLook.BAD), Band(goal / range, StatLook.FAIR_SCORE), Band(1.0, StatLook.GOOD))
        else listOf(Band(goal / range, StatLook.GOOD), Band(minOf(1.0, goal / StatLook.FAIR / range), StatLook.FAIR_SCORE), Band(1.0, StatLook.BAD))
      val bands = edges.filterIndexed { i, b -> b.to > (edges.getOrNull(i - 1)?.to ?: 0.0) }
      StatMeasure(variant, share = clamp(value / range), goalAt = goal / range, bands = bands, score = against(value, goal), deltaScore = deltaScore)
    }
    StatVariant.Trend -> StatMeasure(variant, deltaScore = deltaScore, trend = trendOf(stat.values!!, stat.better, shared?.scale ?: trendScale(listOf(stat.values))))
    StatVariant.Plain -> StatMeasure(variant, deltaScore = deltaScore)
  }
}

/**
 * The one look stats drawn together take, or null when there are fewer than two. They take the plainest look any of them
 * would draw, moved further down while one of them cannot draw it, so a group never mixes a bar with a plain figure.
 * Sparklines in one unit share a scale, so their heights compare.
 */
fun statGroup(children: List<Piece>): StatShared? {
  val stats = children.filterIsInstance<Piece.Stat>()
  if (stats.size < 2) return null
  val start = stats.maxOf { STAT_VARIANTS.indexOf(statMeasure(it).variant) }
  val variant = STAT_VARIANTS.drop(start).first { v -> stats.all { statMeasure(it, StatShared(v)).variant == v } }
  val oneUnit = stats.map { unitOf(it.value) }.toSet().size == 1
  return StatShared(variant, if (variant == StatVariant.Trend && oneUnit) trendScale(stats.map { it.values!! }) else null)
}
