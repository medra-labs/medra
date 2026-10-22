package dev.medra.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.open
import kotlin.math.roundToInt

private val bubbleSide = 16.dp
private val bubbleTop = 10.dp

/**
 * What the bubble shows of a message: a tap that asked the agent sends its words and then `Context:` with what the screen
 * held (data/OpenUiSessions.say). The agent reads both; the person sees their words.
 */
internal fun spoken(said: String): String {
  val at = said.lastIndexOf(dev.medra.app.data.OpenUiSessions.CONTEXT)
  return if (at > 0) said.substring(0, at) else said
}

/** The person's words, in their bubble. It just shows: they wrote it, so there is nothing to reveal. */
@Composable
fun SentBubble(text: String, modifier: Modifier = Modifier) {
  val tone = MaterialTheme.colorScheme.surfaceVariant
  Text(
    text,
    modifier.drawBehind { drawRoundRect(tone, cornerRadius = CornerRadius(20.dp.toPx())) }.padding(horizontal = bubbleSide, vertical = bubbleTop),
    style = MaterialTheme.typography.bodyLarge,
  )
}
