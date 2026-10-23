package dev.medra.app.ui.actions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.medra.app.R

/** How an editor's save looks while nothing changed: dimmed this much, and not tappable. */
const val SAVE_DIMMED_ALPHA = 0.35f

/**
 * The one way an editor saves, for every editor in the app (docs/DESIGN.md): a check icon in its header, named for
 * TalkBack. While nothing [changed] (or what is typed cannot be kept) it is dimmed and does nothing; tapped, it turns while
 * [onSave] runs and then says how it went in its own square, as every [ActionButton] does.
 */
@Composable
fun SaveIcon(changed: Boolean, onSave: suspend () -> Boolean, modifier: Modifier = Modifier, tag: String = "editor-save") {
  ActionButton(
    label = stringResource(R.string.editor_save),
    workingLabel = stringResource(R.string.editor_saving),
    doneLabel = stringResource(R.string.editor_saved),
    errorLabel = stringResource(R.string.editor_not_saved),
    icon = "check",
    variant = ActionVariant.Ghost,
    size = ActionSize.Icon,
    enabled = changed,
    modifier = modifier.alpha(if (changed) 1f else SAVE_DIMMED_ALPHA).semantics { if (!changed) disabled() }.testTag(tag),
    action = { changed && onSave() },
  )
}

/**
 * An editor's header: how to leave it on the left ([closeIcon]: the back arrow of a screen, or the cross of an editor
 * opened in place, which leaves what was there), an optional [title], and [SaveIcon] on the right.
 */
@Composable
fun EditorHeader(
  changed: Boolean,
  onSave: suspend () -> Boolean,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
  closeIcon: String = "x",
  closeLabel: String = stringResource(if (closeIcon == "arrow-left") R.string.back else R.string.cancel),
  title: String? = null,
  tag: String = "editor",
  saveTag: String = "$tag-save",
  closeTag: String = "$tag-close",
  /** Whether the way out is drawn: a screen under the bar that has Atrás leaves it to the bar (ui/actions/TopBack.kt). */
  showClose: Boolean = true,
) {
  Row(modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    if (showClose) MedraButton(onClick = onClose, icon = closeIcon, description = closeLabel, variant = ButtonVariant.Ghost, size = ButtonSize.Icon, modifier = Modifier.testTag(closeTag))
    if (title != null) Text(title, Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1)
    else Box(Modifier.weight(1f))
    SaveIcon(changed, onSave, tag = saveTag)
  }
}
