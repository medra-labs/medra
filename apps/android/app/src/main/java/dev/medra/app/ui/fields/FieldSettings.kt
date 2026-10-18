package dev.medra.app.ui.fields

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.settings.MotionSettings

/**
 * What a person may want to change about the bars and fields, each with its default. The times are elastic-ui's own, in
 * milliseconds (ChatComposer, SearchMorph); [millis] turns them to zero when the person asks for less motion.
 */
data class FieldSettings(
  /** The height of the bar where the person asks, at home and in a conversation (they travel into each other). */
  val barHeight: Dp = 52.dp,
  /** The radius of its ends and of its corners once it grows past one line. */
  val barRadius: Dp = 26.dp,
  /** The gap between the bar and the send button once the button has pulled out of it. */
  val dropGap: Dp = 8.dp,
  /** How far inside the bar's end the send button rests, so the two read as one. */
  val dropTuck: Dp = 4.dp,
  /** How far apart two liquid shapes still join (the blur radius of the join). */
  val liquidReach: Dp = 4.dp,
  /** How many lines the bar grows to before the text scrolls inside it. */
  val maxLines: Int = 6,
  /** The microphone inside the bar. Off leaves only the text. */
  val voice: Boolean = true,
  /** The bar making room for the button, and the button pulling out. */
  val pullMillis: Int = 500,
  /** The send arrow coming into focus once the button is out: how long it takes and how long it waits. */
  val arrowInMillis: Int = 300,
  val arrowDelayMillis: Int = 150,
  val arrowOutMillis: Int = 150,
  /** A field lifting to the raised tone on focus, and settling back. */
  val liftMillis: Int = 150,
  /** A search widening into its field, folding back, and its text coming into focus once there is room. */
  val searchOpenMillis: Int = 350,
  val searchCloseMillis: Int = 250,
  val searchTextDelayMillis: Int = 120,
  val searchTextMillis: Int = 300,
  val searchTextLeaveMillis: Int = 100,
  /** The width of a search that is only its icon. */
  val searchClosedWidth: Dp = 40.dp,
) {
  /** [value] as it is for this person: zero under reduced motion. */
  fun millis(value: Int, motion: MotionSettings): Int = if (motion.reduced) 0 else value
}

val LocalFieldSettings = staticCompositionLocalOf { FieldSettings() }

/** elastic-ui's curves (styles/tokens), which the composer and the search follow. */
val GlideEase = CubicBezierEasing(0.38f, 0.49f, 0f, 1f)
val SoftEase = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
val EmphasizedEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
