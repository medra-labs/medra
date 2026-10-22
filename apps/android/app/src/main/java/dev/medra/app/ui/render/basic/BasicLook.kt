package dev.medra.app.ui.render.basic

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The sizes and tones of the basic and form pieces, kept as one typed setting with defaults so the look can change without
 * touching the pieces. Durations are not here: they come from MotionSettings.
 */
data class BasicLook(
  /** The corners of a field's tray. */
  val trayRadius: Dp = 14.dp,
  val checkSize: Dp = 20.dp,
  val checkRadius: Dp = 6.dp,
  /** The track of a slider is a tray this tall, and its thumb is one plain disc. */
  val sliderHeight: Dp = 28.dp,
  val sliderThumb: Dp = 20.dp,
  val switchWidth: Dp = 44.dp,
  val switchHeight: Dp = 26.dp,
  val switchThumb: Dp = 20.dp,
  /** The thickness of the line that slides under the chosen tab. */
  val tabLine: Dp = 2.dp,
  /** How much of the danger or warning colour a callout takes over its surface: a soft tint, not a fill. */
  val calloutTint: Float = 0.08f,
  /** A piece that does nothing when tapped is dimmed to this. */
  val inertAlpha: Float = 0.45f,
  /** What the person did not choose, in a group where they chose something that answered back, steps back to this. */
  val steppedBackAlpha: Float = 0.45f,
  /** The mark of what a tap asks the agent: the bar's send arrow. A row carries it in a disc, a chip or a button beside its words. */
  val asksIcon: String = "arrow-up",
  /** The mark of what a tap opens. */
  val opensIcon: String = "chevron-right",
  /** The disc a row's or a card's mark sits in, and the glyph inside it or beside words. */
  val markDisc: Dp = 26.dp,
  val markGlyph: Dp = 14.dp,
  /** Over a photo a mark's disc takes the page's tone at this strength, so it reads on a white product shot and on a dark one. */
  val markOverPhoto: Float = 0.88f,
  /** A range at least this wide moves by whole numbers; a narrower one by tenths. */
  val wholeStepFrom: Double = 10.0,
  val fineStep: Double = 0.1,
)

val LocalBasicLook = staticCompositionLocalOf { BasicLook() }

/** Where the thumb of a slider is along its track, from 0 to 1. A flat range sits at the start. */
fun sliderFraction(value: Double, min: Double, max: Double): Float =
  if (max <= min) 0f else ((value - min) / (max - min)).coerceIn(0.0, 1.0).toFloat()

/** The value a fraction of the track stands for, snapped to [step] and kept inside the range. */
fun sliderValue(fraction: Float, min: Double, max: Double, step: Double): Double {
  val raw = min + fraction.coerceIn(0f, 1f) * (max - min)
  if (step <= 0.0) return raw
  val snapped = min + Math.round((raw - min) / step) * step
  // Rounding in units of the step leaves no float dust such as 0.30000000000000004.
  return (Math.round(snapped / step) * step).coerceIn(min, max)
}

/** How far a slider moves at a time. */
fun BasicLook.sliderStep(min: Double, max: Double): Double = if (max - min >= wholeStepFrom) 1.0 else fineStep

/**
 * The fraction of the track a touch at [x] means, when the thumb's centre travels from half a thumb in to half a thumb
 * short of the end, so the thumb stays inside the track at both ends.
 */
fun sliderFractionAt(x: Float, width: Float, thumb: Float): Float {
  val travel = width - thumb
  return if (travel <= 0f) 0f else ((x - thumb / 2f) / travel).coerceIn(0f, 1f)
}

/** The width of a slider's fill: it reaches the thumb's far side, so the thumb always rests on the fill. */
fun sliderFillWidth(fraction: Float, width: Float, thumb: Float): Float = thumb + fraction.coerceIn(0f, 1f) * (width - thumb).coerceAtLeast(0f)
