package dev.medra.app.ui.motion

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import dev.medra.app.settings.MotionSettings
import dev.medra.app.ui.components.FadingText

/** How long the old words take to leave and the new ones to come into focus, and when the new ones start. */
data class TextSwap(val outMillis: Int, val inMillis: Int, val inDelayMillis: Int)

/** The old words leave first, in half a close, and the new ones come in on an opening; with less motion, at once. */
fun textSwap(motion: MotionSettings): TextSwap =
  if (motion.reduced) TextSwap(0, 0, 0) else TextSwap(motion.closeMillis / 2, motion.openMillis, motion.closeMillis / 2)

private fun softSwap(swap: TextSwap): ContentTransform =
  ContentTransform(fadeIn(tween(swap.inMillis, swap.inDelayMillis, EaseSoft)), fadeOut(tween(swap.outMillis, easing = EaseSoft)), sizeTransform = SizeTransform(clip = false))

/**
 * One line whose words can change while it is on screen, such as a conversation's title that arrives after the first
 * words stood in for it. It never jumps: the line keeps its place and size, the old words fade out and the new ones come
 * into focus where they were. Text never scales. With less motion the words just change.
 */
@Composable
fun SoftText(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
  val swap = textSwap(LocalMotion.current)
  if (swap.inMillis == 0 && swap.outMillis == 0) {
    FadingText(text, modifier, style, color)
    return
  }
  AnimatedContent(targetState = text, modifier = modifier, contentAlignment = Alignment.CenterStart, transitionSpec = { softSwap(swap) }, label = "soft-text") { shown ->
    FadingText(shown, style = style, color = color)
  }
}
