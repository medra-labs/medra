package dev.medra.app.ui.feedback

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import dev.medra.app.ui.components.TextMorph
import dev.medra.app.ui.motion.EaseSoft
import dev.medra.app.ui.motion.LocalContainerMotion
import dev.medra.app.ui.motion.LocalMotion
import kotlinx.coroutines.delay

/** Whether a status has to wait before it shows, and so whether it comes into focus when it does. */
internal fun statusWaits(delayMillis: Int): Boolean = delayMillis > 0

/**
 * A line that says what is going on (elastic-ui's StatusText). While [working] it shimmers ("Searching the web"); every
 * new [text] turns from the last one with [TextMorph] instead of being replaced, and once done it turns into what came
 * of it ("Read 3 sources"). When it fails ([error]) it turns the same way into what went wrong, and into the error
 * colour: no icon, no box. Short text only.
 *
 * With [delayMillis] it waits that long before it shows, and comes into focus then: a wait shorter than that shows
 * nothing at all, instead of a flash that is gone before it can be read.
 */
@Composable
fun StatusText(
  text: String,
  modifier: Modifier = Modifier,
  working: Boolean = false,
  error: Boolean = false,
  delayMillis: Int = 0,
  style: TextStyle = MaterialTheme.typography.labelMedium,
  color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
  val motion = LocalMotion.current
  val look = LocalFeedbackMotion.current
  val container = LocalContainerMotion.current
  val colors = MaterialTheme.colorScheme
  var shown by remember { mutableStateOf(!statusWaits(delayMillis)) }
  val appear = remember { Animatable(if (statusWaits(delayMillis) && !motion.reduced) 0f else 1f) }
  LaunchedEffect(Unit) {
    if (!statusWaits(delayMillis)) return@LaunchedEffect
    delay(delayMillis.toLong())
    shown = true
    appear.animateTo(1f, tween(if (motion.reduced) 0 else container.waveItemMillis, easing = EaseSoft))
  }
  if (!shown) return
  // Working text is in the strong colour (the shimmer fades it back); at rest it is the caller's; failing is the error's.
  val target = when {
    error -> colors.error
    working -> colors.onBackground
    else -> color
  }
  val tone by animateColorAsState(if (motion.reduced && working && !error) color else target, tween(if (motion.reduced) 0 else look.textMorphMillis, easing = EaseSoft), label = "status-tone")
  val sheen = rememberSheen(working && !error)
  TextMorph(
    text,
    style = style,
    color = tone,
    modifier = modifier
      // Announced while it works, so each new step is read out, and at once when it fails.
      .then(if (working || error) Modifier.semantics { liveRegion = if (error) LiveRegionMode.Assertive else LiveRegionMode.Polite } else Modifier)
      .graphicsLayer { alpha = appear.value }
      .sheen({ sheen.value }, look.sheenFaint, on = working && !error && !motion.reduced),
  )
}
