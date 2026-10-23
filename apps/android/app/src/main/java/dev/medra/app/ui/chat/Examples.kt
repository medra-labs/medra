package dev.medra.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.Example
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.LocalOpenMotion
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.motion.staggered

/**
 * What an empty conversation offers to ask (docs/DECISIONS.md, "Examples in an empty conversation"): a few requests made
 * from what the person has, each a row with its icon on a surface tone, under a quiet line. A tap sends it as if it were
 * written in the bar, and it travels up into the thread the same way. They come into focus one after another and leave
 * with the first message.
 */
@Composable
fun ChatExamples(examples: List<Example>, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
  if (examples.isEmpty()) return
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val overlap = LocalOpenMotion.current.blockOverlap
  val reveal = remember { Animatable(if (motion.reduced) 1f else 0f) }
  LaunchedEffect(Unit) { reveal.animateTo(1f, motion.open()) }
  val parts = examples.size + 1
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Meta(stringResource(R.string.chat_examples_title), Modifier.padding(start = 4.dp, bottom = 2.dp).alpha(staggered(reveal.value, 0, parts, overlap)))
    examples.forEachIndexed { i, example ->
      val shape = RoundedCornerShape(16.dp)
      Row(
        Modifier.fillMaxWidth().alpha(staggered(reveal.value, i + 1, parts, overlap)).heightIn(min = 48.dp).clip(shape).background(colors.surfaceContainer, shape)
          .pressTone(shape, role = Role.Button) { onPick(example.text) }
          .padding(horizontal = 14.dp, vertical = 12.dp)
          .testTag("example-$i"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
          (lucide(example.icon) ?: lucide("sparkles"))?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
        }
        Text(example.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
      }
    }
  }
}

/**
 * The mark of an incognito conversation, under its header for as long as it is open: a quiet line with its icon that says
 * nothing of it is kept.
 */
@Composable
fun IncognitoLine(modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  Row(
    modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.surfaceContainer).padding(horizontal = 12.dp, vertical = 8.dp).testTag("incognito-line"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    lucide("hat-glasses")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurface) }
    Column(Modifier.weight(1f)) {
      Text(stringResource(R.string.incognito_title), style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
      Text(stringResource(R.string.incognito_line), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
  }
}
