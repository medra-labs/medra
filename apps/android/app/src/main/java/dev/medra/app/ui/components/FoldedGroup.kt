package dev.medra.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide

/**
 * A section of a knowledge or log screen, folded by default (docs/DECISIONS.md, "Less text"): its name and how many it
 * holds on one line with a chevron, and its rows once it is opened. [trailing] goes at the end of the line (an action on
 * the whole section). The open state is kept per [id] while the screen lives.
 */
@Composable
fun FoldedGroup(id: String, title: String, count: Int?, modifier: Modifier = Modifier, startOpen: Boolean = false, trailing: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
  var open by rememberSaveable(id) { mutableStateOf(startOpen) }
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val countText = count?.toString()
  Column(modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Row(
        Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).pressTone(RoundedCornerShape(12.dp), role = Role.Button) { open = !open }
          .semantics { stateDescription = if (open) "open" else "closed" }.padding(horizontal = 8.dp).testTag("group-$id"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
        if (countText != null) Text(countText, Modifier.testTag("group-count-$id"), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
      }
      if (open) trailing?.invoke()
    }
    AnimatedVisibility(
      open,
      enter = fadeIn(tween(if (motion.reduced) 0 else 300, if (motion.reduced) 0 else 150, MedraEase)) + expandVertically(tween(if (motion.reduced) 0 else 450, easing = MedraEase)),
      exit = fadeOut(tween(if (motion.reduced) 0 else 120, easing = MedraEase)) + shrinkVertically(tween(if (motion.reduced) 0 else 300, easing = MedraEase)),
    ) { Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) { content() } }
  }
}
