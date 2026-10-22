package dev.medra.app.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.basic.LocalBasicLook
import dev.medra.app.ui.render.lucide

/**
 * The quiet line a page opened from an answer leaves under it, "Abriste: Lisboa" (docs/DECISIONS.md, "Connectors and
 * tapping to open a page, the choices"). A tap opens the page again from what the server kept; it carries the chevron, the
 * mark of what opens.
 */
@Composable
fun OpenedLine(title: String, modifier: Modifier = Modifier, onOpen: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    // The press reaches a little past the words, so the line keeps its place under the answer.
    modifier.offset(x = (-8).dp).pressTone(RoundedCornerShape(10.dp), onClick = onOpen).padding(horizontal = 8.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(stringResource(R.string.page_opened, title), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
    lucide(LocalBasicLook.current.opensIcon)?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant) }
  }
}
