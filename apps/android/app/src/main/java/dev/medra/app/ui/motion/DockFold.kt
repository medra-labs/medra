package dev.medra.app.ui.motion

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import kotlin.math.roundToInt

/**
 * How far the dock is folded out, 0 to 1. It collapses a moment after the apps start to leave and opens at once when they
 * come back, so the apps leave before the shape folds.
 */
@Composable
fun rememberDockFold(open: Boolean): State<Float> {
  val motion = LocalMotion.current
  val dock = LocalDockMotion.current
  return animateFloatAsState(
    targetValue = if (open) 1f else 0f,
    animationSpec = motion.tweenOrSnap(dock.foldMillis, if (open) 0 else dock.foldLeaveDelayMillis),
    label = "dock-fold",
  )
}

/**
 * A row whose height follows [fold] and whose [count] items step aside one after another, each with the soft wipe edge,
 * sinking a little. Coming back they return in the same order.
 */
@Composable
fun FoldingRow(count: Int, open: Boolean, fold: State<Float>, modifier: Modifier = Modifier, item: @Composable (Int) -> Unit) {
  val motion = LocalMotion.current
  val dock = LocalDockMotion.current
  val delays = remember(count, dock.appStaggerMillis) { staggerDelays(count, dock.appStaggerMillis) }
  val liftPx = with(LocalDensity.current) { dock.appLift.toPx() }
  Row(
    modifier.fillMaxWidth().clipToBounds().layout { measurable, constraints ->
      val placeable = measurable.measure(constraints)
      val h = (placeable.height * fold.value).roundToInt()
      layout(placeable.width, h) { placeable.place(0, 0) }
    },
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    repeat(count) { i ->
      val shown = animateFloatAsState(if (open) 1f else 0f, motion.tweenOrSnap(dock.appMillis, delays[i]), label = "dock-app-$i")
      Box(Modifier.softWipe(fraction = { shown.value }, leaving = { !open }, soft = dock.softEdge, liftPx = liftPx, scale = dock.appScale)) { item(i) }
    }
  }
}

/** The small bar at the bottom that brings the apps back, or sends them away again. */
@Composable
fun DockHandle(open: Boolean, visible: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val motion = LocalMotion.current
  val dock = LocalDockMotion.current
  val shown = animateFloatAsState(if (visible) 1f else 0f, motion.tweenOrSnap(dock.handleMillis), label = "dock-handle")
  if (shown.value <= 0f) return
  val label = stringResource(if (open) R.string.hide_apps else R.string.show_apps)
  Box(
    modifier.alpha(shown.value).size(width = 120.dp, height = 18.dp).clickable(
      interactionSource = remember { MutableInteractionSource() },
      indication = null,
      role = Role.Button,
      onClickLabel = label,
      onClick = onClick,
    ),
    contentAlignment = Alignment.Center,
  ) {
    Box(Modifier.size(width = 36.dp, height = 4.dp).alpha(0.45f).background(MaterialTheme.colorScheme.onSurfaceVariant, RoundedCornerShape(2.dp)))
  }
}
