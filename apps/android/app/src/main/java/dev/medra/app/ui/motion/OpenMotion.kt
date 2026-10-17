package dev.medra.app.ui.motion

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.settings.MotionSettings

/**
 * What opening in place adds to [MotionSettings]: how the shape and its content are timed against each other, and the
 * size of the sheet it opens into. Durations still come from MotionSettings; these are shares of them, so one setting
 * changes the whole feel.
 */
data class OpenMotion(
  /** The share of the opening time the shape runs alone, before its content starts to arrive. */
  val contentDelayShare: Float = 0.5f,
  /** The share of the closing time the content takes to leave, before the shape folds back. */
  val contentLeaveShare: Float = 0.4f,
  /** How much the wipe of one block overlaps the wipe of the next. */
  val blockOverlap: Float = 0.6f,
  /** The height of the soft edge of a wipe. */
  val wipeEdge: Dp = 48.dp,
  /** How dark the scrim behind an open page gets. */
  val scrim: Float = 0.32f,
  /** How far a pressed piece moves toward the ink colour. */
  val pressedTone: Float = 0.12f,
  /** The strip of the screen a page leaves uncovered, and the radius of its top corners. */
  val topGap: Dp = 36.dp,
  val topCorner: Dp = 28.dp,
  /** A tap older than this does not say where a page opens from. */
  val originMaxAgeMillis: Long = 1000,
)

val LocalOpenMotion = staticCompositionLocalOf { OpenMotion() }

/** The milliseconds of each stage of an opening and a closing, in the order they run. */
data class OpenTimeline(val shapeOpen: Int, val contentDelay: Int, val contentOpen: Int, val contentLeave: Int, val shapeFold: Int)

/** Opening: the shape grows while the content waits, then arrives. Closing: the content leaves, then the shape folds back. */
fun OpenMotion.timeline(motion: MotionSettings): OpenTimeline {
  val leave = (motion.closeMillis * contentLeaveShare).toInt()
  return OpenTimeline(
    shapeOpen = motion.openMillis,
    contentDelay = (motion.openMillis * contentDelayShare).toInt(),
    contentOpen = motion.wipeMillis,
    contentLeave = leave,
    shapeFold = motion.closeMillis - leave,
  )
}
