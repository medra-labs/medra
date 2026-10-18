package dev.medra.app.ui.feedback

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import dev.medra.app.ui.motion.LocalMotion

/**
 * Where the bright band of elastic-ui's `text-shimmer` is on a line of [width], as the start, peak and end of its
 * gradient. The reference masks the text with a gradient 2.5 lines wide (faint to 40%, full at 50%, faint from 60%)
 * and slides it from `100%` to `-50%` of the free space: the band enters from the left of the line and leaves
 * through its right end, so each turn is one clean sweep.
 */
internal fun sheenBand(progress: Float, width: Float): Triple<Float, Float, Float> {
  val offset = -1.5f * width + progress.coerceIn(0f, 1f) * 2.25f * width
  return Triple(offset + width, offset + 1.25f * width, offset + 1.5f * width)
}

/**
 * The progress of a sheen, 0 to 1 and round again every [dev.medra.app.ui.feedback.FeedbackMotion.sheenMillis], while
 * [active]. It does not run when it is off or when motion is reduced, so a still line costs no frame.
 */
@Composable
internal fun rememberSheen(active: Boolean): State<Float> {
  val motion = LocalMotion.current
  val millis = LocalFeedbackMotion.current.sheenMillis
  val turn = remember { Animatable(0f) }
  val running = active && !motion.reduced && millis > 0
  LaunchedEffect(running, millis) {
    if (!running) return@LaunchedEffect
    while (true) {
      turn.snapTo(0f)
      turn.animateTo(1f, tween(millis, easing = LinearEasing))
    }
  }
  return turn.asState()
}

/**
 * The letters outside a moving band show fainter ([faint] of their strength) and the band at full strength, as a mask
 * over whatever is drawn: the text keeps its colour, so it holds on text that moves in layers of its own, as
 * [dev.medra.app.ui.components.TextMorph]'s do. Off, it draws the content as it is.
 */
fun Modifier.sheen(progress: () -> Float, faint: Float, on: Boolean = true): Modifier =
  if (!on) this
  else graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    if (size.width <= 0f) return@drawWithContent
    val (start, peak, end) = sheenBand(progress(), size.width)
    val brush = Brush.horizontalGradient(
      0f to Color.Black.copy(alpha = faint),
      ((peak - start) / (end - start)) to Color.Black,
      1f to Color.Black.copy(alpha = faint),
      startX = start,
      endX = end,
    )
    drawRect(brush, blendMode = BlendMode.DstIn)
  }
