package dev.medra.app.ui.actions

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import dev.medra.app.contract.Tone
import dev.medra.app.ui.motion.ElasticEase
import dev.medra.app.ui.motion.ShimmerText
import dev.medra.app.ui.render.toneColor
import kotlinx.coroutines.delay

/**
 * A line that says what is going on (elastic-ui's StatusText). While [working] it shimmers ("Searching the web..."); every
 * new text turns into the next instead of being replaced, and once done it turns into what came of it. When it fails it
 * turns the same way into what went wrong and takes the danger colour: no icon, no box. The one way the app says that
 * something is under way. Short text only.
 *
 * With [delayMillis] it waits that long before showing and then comes into focus: a wait shorter than that shows
 * nothing at all, instead of a flash of "Loading..." that is gone before it can be read. It is announced as it changes.
 */
@Composable
fun StatusText(
  text: String,
  modifier: Modifier = Modifier,
  working: Boolean = false,
  error: Boolean = false,
  delayMillis: Int = 0,
  style: TextStyle = MaterialTheme.typography.bodyMedium,
  color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
  val look = actionSettings()
  var shown by remember { mutableStateOf(delayMillis <= 0) }
  LaunchedEffect(delayMillis) {
    if (delayMillis > 0) {
      delay(delayMillis.toLong())
      shown = true
    }
  }
  if (!shown) return
  val ink by animateColorAsState(if (error) toneColor(Tone.Danger) else color, tween(look.inkMillis, easing = ElasticEase.Emphasized), label = "status ink")
  // A text that waited for its turn comes into focus rather than switching on: a fade, as the reference does on a phone.
  val arrive = remember { Animatable(if (delayMillis > 0) 0f else 1f) }
  LaunchedEffect(Unit) { if (arrive.value < 1f) arrive.animateTo(1f, tween(look.arriveMillis, easing = ElasticEase.Soft)) }
  MorphText(text, modifier.graphicsLayer { alpha = arrive.value }.semantics { liveRegion = if (error) LiveRegionMode.Assertive else LiveRegionMode.Polite }) { value ->
    if (working && !error) ShimmerText(value, style = style, color = ink) else Text(value, style = style, color = ink)
  }
}
