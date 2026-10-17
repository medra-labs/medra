package dev.medra.app.ui.render.basic

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.press

/**
 * A box that fills with the fill tone once checked, and whose tick is drawn along its stroke as it appears and undrawn as
 * it goes, starting a beat after the fill so it lands on colour (elastic-ui's checkbox).
 */
@Composable
fun CheckBox(checked: Boolean, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val look = LocalBasicLook.current
  val fill by animateColorAsState(if (checked) colors.primary else colors.surfaceContainer, motion.press(), label = "check fill")
  val drawn by animateFloatAsState(if (checked) 1f else 0f, tween(motion.pressMillis, delayMillis = if (checked) motion.pressMillis / 2 else 0, easing = MedraEase), label = "check tick")
  val ink = colors.onPrimary
  Box(modifier.size(look.checkSize).background(fill, RoundedCornerShape(look.checkRadius)), contentAlignment = Alignment.Center) {
    Canvas(Modifier.size(look.checkSize * 0.7f)) {
      if (drawn <= 0f) return@Canvas
      val tick = Path().apply {
        moveTo(size.width * 0.18f, size.height * 0.54f)
        lineTo(size.width * 0.42f, size.height * 0.76f)
        lineTo(size.width * 0.84f, size.height * 0.26f)
      }
      val part = Path()
      val measure = PathMeasure().apply { setPath(tick, false) }
      measure.getSegment(0f, measure.length * drawn, part, true)
      drawPath(part, ink, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
  }
}
