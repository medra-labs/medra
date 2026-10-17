package dev.medra.app.ui.components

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
 * A short text that changes into another instead of being replaced: the old words fade out as the new ones come in,
 * on the one curve (elastic-ui's TextMorph). A line that shimmers keeps its shimmer through this. Plain text when the
 * person asks for less motion.
 */
@Composable
fun TextMorph(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
  val motion = LocalMotion.current
  if (motion.reduced) {
    Text(text, modifier, color = color, style = style)
    return
  }
  AnimatedContent(
    text,
    modifier,
    transitionSpec = { fadeIn(tween(motion.openMillis, motion.closeMillis / 2, MedraEase)) togetherWith fadeOut(tween(motion.closeMillis, easing = MedraEase)) },
    label = "text-morph",
  ) { Text(it, color = color, style = style) }
}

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
