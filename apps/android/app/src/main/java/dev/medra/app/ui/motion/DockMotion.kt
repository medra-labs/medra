package dev.medra.app.ui.motion

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.settings.MotionSettings

/**
 * How the dock folds away and comes back, from the web demo (Phone.vue): each app lifts and shrinks a little while it wipes
 * out, one after another, and the row collapses once they are going. Kept apart from MotionSettings so the dock can be tuned
 * without touching the shared durations.
 */
data class DockMotion(
  val appMillis: Int = 450,
  /** The gap between one app and the next, in both directions. */
  val appStaggerMillis: Int = 45,
  /** How far an app sinks as it leaves. */
  val appLift: Dp = 14.dp,
  val appScale: Float = 0.9f,
  val foldMillis: Int = 550,
  /** The row starts to collapse a moment after the first app starts to go, so the apps leave before the shape folds. */
  val foldLeaveDelayMillis: Int = 120,
  val handleMillis: Int = 300,
  /** How soft the wipe edge is, as a share of the height it crosses. */
  val softEdge: Float = 0.35f,
)

/**
 * How the home and a conversation hand over to each other: the home's content wipes out first and the bar travels for the
 * whole opening, so the content leaves before the shape folds back. Shares of the opening or closing time.
 */
data class TravelMotion(
  /** The share of the time the home's content takes to wipe out. */
  val leaveFraction: Float = 0.45f,
  /** How long into the opening the conversation waits before it comes in, so the bar is already on its way. */
  val arriveDelayFraction: Float = 0.3f,
  /** How long into the closing the home's content waits before it wipes back in. */
  val returnDelayFraction: Float = 0.35f,
  /** How fast the conversation's own content leaves when it closes, as a share of the closing time. */
  val chatLeaveFraction: Float = 0.5f,
)

val LocalDockMotion = staticCompositionLocalOf { DockMotion() }
val LocalTravelMotion = staticCompositionLocalOf { TravelMotion() }

/** When each of [count] items starts, one after another. */
fun staggerDelays(count: Int, stepMillis: Int): List<Int> = List(count.coerceAtLeast(0)) { it * stepMillis.coerceAtLeast(0) }

/** A share of a duration in whole milliseconds. */
fun fractionOf(millis: Int, share: Float): Int = (millis * share.coerceIn(0f, 1f)).toInt()

/** A tween on the shared curve, or an instant change when the person asks for less motion. */
fun <T> MotionSettings.tweenOrSnap(millis: Int, delayMillis: Int = 0): FiniteAnimationSpec<T> =
  if (reduced || millis <= 0) snap(0) else tween(millis, delayMillis, MedraEase)
