package dev.medra.app.ui.motion

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp

/**
 * What appears or disappears wipes with a soft edge from the top down, not with a uniform fade (DESIGN.md, "Soft edges").
 * [reveal] is read while drawing, so a moving value redraws this and nothing else. When [leaving], the top goes first.
 */
fun Modifier.softWipe(reveal: () -> Float, leaving: () -> Boolean, edge: Dp): Modifier =
  graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val shown = reveal()
    if (shown >= 1f) return@drawWithContent
    val soft = edge.toPx().coerceIn(1f, size.height.coerceAtLeast(1f))
    val gone = leaving()
    val front = wipeFront(if (gone) 1f - shown else shown, size.height, soft)
    val brush =
      if (gone) Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = front - soft, endY = front)
      else Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent, startY = front - soft, endY = front)
    drawRect(brush, blendMode = BlendMode.DstIn)
  }

/**
 * The alpha of the wipe mask at the top, at its two corners and at the bottom, as (position, alpha) pairs from 0 to 1 down
 * the height. [fraction] is how much is shown: coming in, the edge sweeps from top to bottom and reveals what is above it;
 * going out, it sweeps from top to bottom too and hides what is above it. [soft] is the width of the edge.
 */
fun wipeStops(fraction: Float, soft: Float, leaving: Boolean): List<Pair<Float, Float>> {
  val f = fraction.coerceIn(0f, 1f)
  val s = soft.coerceIn(0.01f, 1f)
  // alpha(y) is 1 above the first corner and 0 below the second when coming in, and the other way round going out.
  val alpha: (Float) -> Float =
    if (leaving) {
      val edge = (1f - f) * (1f + s) - s
      { y -> ((y - edge) / s).coerceIn(0f, 1f) }
    } else {
      val edge = f * (1f + s)
      { y -> ((edge - y) / s).coerceIn(0f, 1f) }
    }
  val corners = if (leaving) ((1f - f) * (1f + s) - s).let { listOf(it, it + s) } else (f * (1f + s)).let { listOf(it - s, it) }
  val ys = (listOf(0f) + corners.map { it.coerceIn(0f, 1f) } + 1f).sorted()
  return ys.map { it to alpha(it) }
}

/**
 * Wipes its content in or out with a soft gradient edge, top to bottom, not with a uniform fade. [fraction] is read while
 * drawing, so animating it does not recompose. Optionally the content also lifts and shrinks a little ([lift], [scale]).
 */
fun Modifier.softWipe(
  fraction: () -> Float,
  leaving: () -> Boolean = { false },
  soft: Float = 0.35f,
  liftPx: Float = 0f,
  scale: Float = 1f,
): Modifier =
  graphicsLayer {
    val f = fraction()
    val partial = f > 0f && f < 1f
    compositingStrategy = if (partial) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    if (liftPx != 0f) translationY = (1f - f) * liftPx
    if (scale != 1f) {
      val s = scale + (1f - scale) * f
      scaleX = s
      scaleY = s
    }
  }.drawWithContent {
    val f = fraction()
    when {
      f >= 1f -> drawContent()
      f <= 0f -> Unit
      else -> {
        drawContent()
        val stops = wipeStops(f, soft, leaving())
        val brush = Brush.verticalGradient(*stops.map { (y, a) -> y to Color.Black.copy(alpha = a) }.toTypedArray())
        drawRect(brush, blendMode = BlendMode.DstIn)
      }
    }
  }
