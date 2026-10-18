package dev.medra.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrain
import androidx.compose.ui.text.rememberTextMeasurer
import dev.medra.app.ui.feedback.LocalFeedbackMotion
import dev.medra.app.ui.feedback.glyphFrame
import dev.medra.app.ui.feedback.morphPlan
import kotlin.math.max
import kotlin.math.roundToInt
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase

/**
 * A short text that turns into another instead of being replaced (elastic-ui's TextMorph): the letters both share
 * travel to their new places, like an anagram rearranging, while the rest leave and arrive around them, and numbers
 * roll by place value. Letters only move and fade, never scale. At rest it is plain text, so nothing shifts when the
 * morph ends; a person who asks for less motion gets plain text always. A line that shimmers keeps its shimmer through
 * this, since the shimmer is a mask over whatever is drawn.
 */
@Composable
fun TextMorph(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
  val motion = LocalMotion.current
  val look = LocalFeedbackMotion.current
  var shown by remember { mutableStateOf(text) }
  var from by remember { mutableStateOf<String?>(null) }
  val progress = remember { Animatable(1f) }
  LaunchedEffect(text) {
    if (text == shown) return@LaunchedEffect
    if (motion.reduced || look.textMorphMillis <= 0) {
      shown = text
      from = null
      return@LaunchedEffect
    }
    from = shown
    shown = text
    progress.snapTo(0f)
    progress.animateTo(1f, tween(look.textMorphMillis, easing = LinearEasing))
    from = null
  }
  val before = from
  if (before == null || motion.reduced) {
    Text(if (motion.reduced) text else shown, modifier, color = color, style = style)
    return
  }
  val measurer = rememberTextMeasurer()
  val ink = color.takeOrElse { style.color.takeOrElse { LocalContentColor.current } }
  val styled = style.copy(color = ink)
  val old = measurer.measure(before, styled, maxLines = 1, softWrap = false)
  val new = measurer.measure(shown, styled, maxLines = 1, softWrap = false)
  val plan = remember(before, shown) { morphPlan(before, shown) }
  val target = shown
  Spacer(
    modifier
      .semantics { contentDescription = target }
      .layout { measurable, constraints ->
        val grown = MedraEase.transform(progress.value)
        val width = (old.size.width + (new.size.width - old.size.width) * grown).roundToInt()
        val placeable = measurable.measure(constraints.constrain(Constraints.fixed(width, max(old.size.height, new.size.height))))
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
      }
      .drawBehind {
        val line = max(old.size.height, new.size.height).toFloat()
        for (g in plan) {
          val frame = glyphFrame(g.kind, g.roll, progress.value)
          val oldBox = if (g.oldAt >= 0) old.getBoundingBox(g.oldAt) else null
          val newBox = if (g.newAt >= 0) new.getBoundingBox(g.newAt) else null
          val x = when {
            oldBox != null && newBox != null -> oldBox.left + (newBox.left - oldBox.left) * frame.travel
            oldBox != null -> oldBox.left
            else -> newBox!!.left
          }
          val y = (oldBox ?: newBox!!).top + frame.lift * line
          val glyph = if (g.newAt >= 0) glyphAt(target, g.newAt) else glyphAt(before, g.oldAt)
          drawText(measurer, glyph, Offset(x, y), styled.copy(color = ink.copy(alpha = ink.alpha * frame.alpha)), maxLines = 1, softWrap = false)
        }
      },
  )
}

private fun glyphAt(text: String, at: Int): String = text.substring(at, at + Character.charCount(text.codePointAt(at)))

/**
 * An icon that gives way to another in the same place: a cross-fade on the one curve, with no scale (elastic-ui's
 * IconSwap). Keyed by [key], so two icons that look alike but mean different things still swap.
 */
@Composable
fun <K> IconSwap(key: K, modifier: Modifier = Modifier, icon: @Composable (K) -> Unit) {
  val motion = LocalMotion.current
  if (motion.reduced) {
    icon(key)
    return
  }
  AnimatedContent(
    key,
    modifier,
    transitionSpec = { fadeIn(tween(motion.openMillis / 2, motion.closeMillis / 3, MedraEase)) togetherWith fadeOut(tween(motion.closeMillis / 2, easing = MedraEase)) },
    label = "icon-swap",
  ) { icon(it) }
}
