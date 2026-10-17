package dev.medra.app.ui.motion

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle

/**
 * Where the bright band of a shimmer is across a line of [width], as its left and right ends. At zero it waits just
 * before the line and at one it has just left it, so each turn is one clean sweep.
 */
internal fun shimmerBand(progress: Float, width: Float, bandShare: Float): Pair<Float, Float> {
  val band = width * bandShare
  val left = -band + progress.coerceIn(0f, 1f) * (width + band)
  return left to left + band
}

/** A line of status with a light that sweeps across its letters once per [dev.medra.app.settings.MotionSettings.shimmerMillis]. Still when motion is reduced. */
@Composable
fun ShimmerText(
  text: String,
  modifier: Modifier = Modifier,
  style: TextStyle = MaterialTheme.typography.labelSmall,
  color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
  light: Color = MaterialTheme.colorScheme.onBackground,
) {
  val motion = LocalMotion.current
  if (motion.reduced || motion.shimmerMillis <= 0) {
    Text(text, modifier, color = color, style = style)
    return
  }
  val share = LocalConversationMotion.current.shimmerBand
  val turn = rememberInfiniteTransition(label = "shimmer").animateFloat(0f, 1f, infiniteRepeatable(tween(motion.shimmerMillis, easing = LinearEasing), RepeatMode.Restart), label = "turn")
  Text(
    text,
    modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
      drawContent()
      val (left, right) = shimmerBand(turn.value, size.width, share)
      drawRect(Brush.horizontalGradient(listOf(Color.Transparent, light, Color.Transparent), startX = left, endX = right), blendMode = BlendMode.SrcAtop)
    },
    color = color,
    style = style,
  )
}
