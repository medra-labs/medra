package dev.medra.app.ui.fields

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import dev.medra.app.ui.motion.canBlur

/**
 * Shapes that belong together, meeting or parting as one liquid (elastic-ui's Liquid): the [shapes] are drawn on a layer
 * of their own, blurred together and cut back to a hard edge, so two that come close join by a neck and one leaving
 * another pulls out as a drop. They are filled with [fill]; [content] sits above and is never filtered. For small round
 * shapes (pills, circles), never for boxes full of content. Below Android 12 the shapes are drawn plainly, without the neck.
 */
@Composable
fun Liquid(fill: Color, modifier: Modifier = Modifier, reach: Dp = LocalFieldSettings.current.liquidReach, shapes: DrawScope.() -> Unit, content: @Composable BoxScope.() -> Unit) {
  val reachPx = with(LocalDensity.current) { reach.toPx() }
  Box(modifier) {
    Box(Modifier.matchParentSize().liquidLayer(fill, reachPx).drawBehind { shapes() })
    content()
  }
}

@Composable
private fun Modifier.liquidLayer(fill: Color, reachPx: Float): Modifier {
  if (!canBlur()) return this
  val effect = remember(fill, reachPx) {
    val blur = RenderEffect.createBlurEffect(reachPx, reachPx, Shader.TileMode.DECAL)
    RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(ColorMatrix(liquidMatrix(fill.toArgb()))), blur).asComposeRenderEffect()
  }
  return graphicsLayer { renderEffect = effect }
}

/** The multiplier and the offset of the cut that turns a blur back into a hard edge: the alpha is `20a - 9`, as in elastic-ui. */
internal const val CutScale = 20f
internal const val CutOffset = -9f

/** What the cut makes of an alpha from 0 to 1 (the blurred edge of a shape): solid from half-way in, gone from about 0.45 out. */
internal fun cutAlpha(alpha: Float): Float = (CutScale * alpha + CutOffset).coerceIn(0f, 1f)

/** The 4x5 colour matrix, in the 0..255 units Android uses: every pixel becomes [argb]'s colour, with the cut alpha. */
internal fun liquidMatrix(argb: Int): FloatArray {
  val r = (argb shr 16 and 0xFF).toFloat()
  val g = (argb shr 8 and 0xFF).toFloat()
  val b = (argb and 0xFF).toFloat()
  return floatArrayOf(
    0f, 0f, 0f, 0f, r,
    0f, 0f, 0f, 0f, g,
    0f, 0f, 0f, 0f, b,
    0f, 0f, 0f, CutScale, CutOffset * 255f,
  )
}
