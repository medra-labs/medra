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
