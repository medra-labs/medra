package dev.medra.app.ui.motion

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember

/** How much of a screen's content is shown, and whether it is on its way out. */
class ScreenWipe(val fraction: State<Float>, val leaving: () -> Boolean)

/**
 * Drives the soft wipe of a screen's own content from the navigation transition: the content wipes out quickly as the screen
 * is left, before the shape folds back, and wipes in after a short wait as the screen is returned to. With no transition
 * around (a preview) it is simply shown.
 */
@Composable
fun rememberScreenWipe(): ScreenWipe {
  val scope = LocalSharedVisibilityScope.current
  val motion = LocalMotion.current
  val travel = LocalTravelMotion.current
  if (scope == null) return remember { ScreenWipe(mutableFloatStateOf(1f), { false }) }
  val transition = scope.transition
  val fraction =
    transition.animateFloat(
      transitionSpec = {
        if (targetState == EnterExitState.Visible) motion.tweenOrSnap(motion.wipeMillis, fractionOf(motion.closeMillis, travel.returnDelayFraction))
        else motion.tweenOrSnap(fractionOf(motion.openMillis, travel.leaveFraction))
      },
      label = "screen-wipe",
    ) { if (it == EnterExitState.Visible) 1f else 0f }
  return ScreenWipe(fraction) { transition.targetState != EnterExitState.Visible }
}
