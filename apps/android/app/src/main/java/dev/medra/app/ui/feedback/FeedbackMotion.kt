package dev.medra.app.ui.feedback

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** elastic-ui's `--ease-soft`: for content fading in, even from start to end so nothing lands with a jolt. */
val EaseSoft = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

/** elastic-ui's `--ease-glide`: a long, gentle landing, for what drifts and settles slowly (the aurora). */
val EaseGlide = CubicBezierEasing(0.38f, 0.49f, 0f, 1f)

/**
 * The timings and sizes of the feedback and list pieces, with elastic-ui's values as defaults. Shapes and positions keep
 * Medra's one curve ([dev.medra.app.ui.motion.MedraEase]); only what fades uses [EaseSoft], and the aurora [EaseGlide].
 * Everything here is a setting, so the look can change without touching the screens.
 */
data class FeedbackMotion(
  /** Something that was not there comes into focus over this long (`blur-in`). On a touch screen it is a plain fade. */
  val appearMillis: Int = 450,
  /** The gap between one item of a wave and the next, and the item after which the gap stops growing. */
  val waveStepMillis: Int = 40,
  val waveMaxIndex: Int = 7,
  /** An item that goes fades where it stands for this long, keeping its room. */
  val leaveMillis: Int = 160,
  /** After the fade, its room folds away over this long (a list that collapses). */
  val foldMillis: Int = 300,
  /** The items that stayed slide to their new place over this long. */
  val slideMillis: Int = 450,
  /** An item that arrives waits this long after the rest started to make room for it. */
  val makeRoomMillis: Int = 300,
  /** Text that becomes other text: letters travel over this long. */
  val textMorphMillis: Int = 350,
  /** A wait shorter than this shows no placeholder at all, so it never flashes. */
  val skeletonDelayMillis: Int = 300,
  /** One crossing of the band over a placeholder. */
  val skeletonSweepMillis: Int = 1800,
  /** The strength of that band over the placeholder, as a share of the text colour. */
  val skeletonBand: Float = 0.06f,
  /** One turn of the status shimmer, and how faint the letters are outside its band. */
  val sheenMillis: Int = 2000,
  val sheenFaint: Float = 0.45f,
  /** The width of the fading edge of a line that runs past its room, and how long it takes to come or go. */
  val fadeEdge: Dp = 24.dp,
  val fadeEdgeMillis: Int = 350,
  /** What an avatar's picture takes to come in. */
  val avatarFadeMillis: Int = 300,
  /** The scroll indicator: a short line that slides down the edge, however long the page. */
  val indicatorLength: Dp = 40.dp,
  val indicatorWidth: Dp = 5.dp,
  val indicatorGrabbedWidth: Dp = 7.dp,
  /** Room kept clear at each end of the edge, and from the edge itself. */
  val indicatorInset: Dp = 8.dp,
  val indicatorEdge: Dp = 6.dp,
  /** How long it stays after the last scroll, and after it first appears (a flash, to say there is more). */
  val indicatorLingerMillis: Int = 900,
  val indicatorFlashMillis: Int = 1400,
  val indicatorFadeMillis: Int = 300,
  /** A scroll that starts within this long of a touch counts as the person's own. */
  val indicatorHandsMillis: Int = 600,
  /** Its strength at rest and while it is held, as a share of the text colour. */
  val indicatorTone: Float = 0.22f,
  val indicatorGrabbedTone: Float = 0.40f,
)

val LocalFeedbackMotion = staticCompositionLocalOf { FeedbackMotion() }

/** How long an item of a wave waits before it starts: its place in the order, up to the cap. */
internal fun FeedbackMotion.waveDelay(index: Int): Int = minOf(index.coerceAtLeast(0), waveMaxIndex) * waveStepMillis
