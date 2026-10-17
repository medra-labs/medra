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
import dev.medra.app.ui.motion.Flight
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.travelled
import kotlin.math.roundToInt

private val bubbleSide = 16.dp
private val bubbleTop = 10.dp

/** The person's words, in their bubble. [fill] is how much of the bubble shows around the text, so a message can start as bare text and gain its bubble. */
@Composable
fun SentBubble(text: String, modifier: Modifier = Modifier, fill: () -> Float = { 1f }) {
  val tone = MaterialTheme.colorScheme.surfaceVariant
  Text(
    text,
    modifier.drawBehind { drawRoundRect(tone.copy(alpha = tone.alpha * fill()), cornerRadius = CornerRadius(20.dp.toPx())) }.padding(horizontal = bubbleSide, vertical = bubbleTop),
    style = MaterialTheme.typography.bodyLarge,
  )
}

/** Where a bubble starts when its text sits where the bar's text [field] does. */
@Composable
fun bubbleOrigin(field: Offset): Offset = with(LocalDensity.current) { Offset(field.x - bubbleSide.toPx(), field.y - bubbleTop.toPx()) }

/**
 * The message in flight: the typed text rises from the bar to the place of its bubble in the thread and gains the
 * bubble on the way. The landing is read as it moves, so it follows a thread that is scrolling to the new answer.
 * [landed] is called on arrival and the real bubble takes over in that frame. [root] is the window position of the
 * box this is drawn in.
 */
@Composable
fun FlyingBubble(flight: Flight, landing: () -> LayoutCoordinates?, root: () -> Offset, landed: () -> Unit) {
  val motion = LocalMotion.current
  val progress = remember(flight) { Animatable(0f) }
  val seen = remember(flight) { arrayOfNulls<Rect>(1) }
  LaunchedEffect(flight) {
    progress.animateTo(1f, motion.open())
    landed()
  }
  // The page is 20 dp from each edge, so a long message wraps as its bubble will.
  Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
    SentBubble(
      flight.text,
      Modifier.offset {
        landing()?.takeIf { it.isAttached }?.let { seen[0] = it.boundsInWindow() }
        val at = travelled(flight.from, seen[0]?.topLeft ?: flight.from, progress.value) - root()
        IntOffset(at.x.roundToInt() - 20.dp.roundToPx(), at.y.roundToInt())
      },
      fill = { progress.value },
    )
  }
}
