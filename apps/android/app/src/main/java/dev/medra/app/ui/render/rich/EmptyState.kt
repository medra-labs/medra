package dev.medra.app.ui.render.rich

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.LocalOpenMotion
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.staggered
import dev.medra.app.ui.render.lucide

/**
 * What a list says while it has nothing to show, as elastic-ui's empty: a large faint icon, a title and a line of help,
 * centred and quiet, arriving as one wave. Whatever can be done next goes in [actions].
 */
@Composable
fun EmptyState(title: String, modifier: Modifier = Modifier, icon: String? = null, description: String? = null, actions: (@Composable () -> Unit)? = null) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val overlap = LocalOpenMotion.current.blockOverlap
  val reveal = remember { Animatable(if (motion.reduced) 1f else 0f) }
  LaunchedEffect(Unit) { reveal.animateTo(1f, motion.open()) }
  val parts = listOfNotNull<@Composable () -> Unit>(
    icon?.let { name -> { lucide(name)?.let { Icon(it, null, Modifier.size(40.dp), tint = colors.onSurfaceVariant.copy(alpha = 0.5f)) } } },
    { Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, textAlign = TextAlign.Center) },
    description?.let { text -> { Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, textAlign = TextAlign.Center) } },
    actions,
  )
  Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    parts.forEachIndexed { i, part -> Box(Modifier.alpha(staggered(reveal.value, i, parts.size, overlap))) { part() } }
  }
}
