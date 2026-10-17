package dev.medra.app.ui.motion

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * What only the conversation needs on top of [dev.medra.app.settings.MotionSettings]: how long a word takes to fade
 * in, how soft the edge of a wipe is and how blurred a piece is before it comes into focus.
 */
data class ConversationMotion(
  /** A word fades in over this long. Words start [dev.medra.app.settings.MotionSettings.wordMillis] apart. */
  val wordFadeMillis: Int = 350,
  /** The height of the soft edge a wipe draws, top to bottom. */
  val wipeEdge: Dp = 64.dp,
  /** The blur a piece starts with where the system can blur (Android 12 and up). */
  val blurRadius: Dp = 8.dp,
  /** How wide the bright band of the status shimmer is, as a share of the line. */
  val shimmerBand: Float = 0.4f,
)

val LocalConversationMotion = staticCompositionLocalOf { ConversationMotion() }
