package dev.medra.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase

/**
 * A screen's title with what the screen is for folded behind an info icon beside it (docs/DECISIONS.md, "Less text"):
 * the paragraph is there for whoever asks and out of the way of whoever knows. The icon is named for TalkBack and a long
 * press says its name; a tap unfolds the note under the title, and another folds it.
 */
@Composable
fun TitleWithNote(title: String, note: String?, modifier: Modifier = Modifier) {
  var open by rememberSaveable(title) { mutableStateOf(false) }
  val motion = LocalMotion.current
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(title, Modifier.weight(1f, fill = false).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
      if (!note.isNullOrBlank()) {
        MedraButton(
          { open = !open },
          icon = if (open) "x" else "info",
          description = stringResource(if (open) R.string.note_hide else R.string.note_show),
          variant = ButtonVariant.Ghost,
          size = ButtonSize.Icon,
          modifier = Modifier.testTag("title-note"),
        )
      }
    }
    if (!note.isNullOrBlank()) {
      val open0 = tween<androidx.compose.ui.unit.IntSize>(if (motion.reduced) 0 else 450, easing = MedraEase)
      AnimatedVisibility(open, enter = fadeIn(tween(if (motion.reduced) 0 else 300, easing = MedraEase)) + expandVertically(open0), exit = fadeOut(tween(if (motion.reduced) 0 else 150, easing = MedraEase)) + shrinkVertically(tween(if (motion.reduced) 0 else 300, easing = MedraEase))) {
        Text(note, Modifier.padding(end = 8.dp, bottom = 4.dp).testTag("title-note-text"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}
