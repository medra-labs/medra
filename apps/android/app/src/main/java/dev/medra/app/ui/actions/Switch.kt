package dev.medra.app.ui.actions

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.medra.app.ui.motion.ElasticEase

/** The track and knob of a switch (elastic-ui's Switch): a track as tall as a label's line, a knob that fits it with room. */
private val Track = 36.dp
private val TrackHeight = 20.dp
private val Knob = 16.dp
private val Inset = 2.dp

/**
 * An on/off switch with its label beside it. The knob slides across on the emphasized ease over 300 ms while the track
 * takes the fill tone over 200 ms; off, the track is a quiet grey and the knob the raised tone. The whole row is the
 * target, so a thumb finds it. Without a [label] only the track is drawn, and the caller names it.
 */
@Composable
fun MedraSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, label: String? = null, enabled: Boolean = true) {
  val look = actionSettings()
  val colors = MaterialTheme.colorScheme
  val track by animateColorAsState(if (checked) colors.primary else colors.outline.copy(alpha = 0.35f), tween(look.switchTrackMillis, easing = ElasticEase.Out), label = "switch track")
  val knob by animateColorAsState(if (checked) colors.onPrimary else colors.surfaceContainer, tween(look.switchKnobMillis, easing = ElasticEase.Emphasized), label = "switch knob")
  val x by animateDpAsState(switchKnobX(checked, Track, Knob, Inset), tween(look.switchKnobMillis, easing = ElasticEase.Emphasized), label = "switch x")
  Row(
    modifier
      .alpha(if (enabled) 1f else 0.5f)
      .defaultMinSize(minHeight = look.size)
      .toggleable(checked, enabled, Role.Switch, onValueChange = onCheckedChange),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    if (label != null) Text(label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium)
    Box(Modifier.size(Track, TrackHeight).background(track, CircleShape)) {
      Box(Modifier.offset(x, (TrackHeight - Knob) / 2).size(Knob).background(knob, CircleShape))
    }
  }
}
