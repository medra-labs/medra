package dev.medra.app.ui.chat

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import dev.medra.app.ui.components.FadingText
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide

/** A line the person wrote while a turn worked, as the log has it: [id] on the server, and whether an agent [read] it. */
data class SteerLine(val text: String, val id: String? = null, val read: Boolean = false)

/** A line written while a turn worked that the log does not show yet: [id] once the server took it, null while it waits on the phone. */
data class Queued(val key: Long, val text: String, val id: String? = null)

/**
 * What waits for an agent to read it, oldest first: the lines of the last turn no agent has read, then the ones this phone
 * holds that the log does not show yet (not sent, not taken because the turn had just ended, or on their way). A line the
 * log already shows is not counted twice.
 */
fun queuedLines(turns: List<ChatTurn>, outbox: List<Queued>): List<SteerLine> {
  val last = turns.lastOrNull()
  val logged = last?.steers.orEmpty()
  val shown = logged.mapNotNull { it.id }.toSet()
  return logged.filterNot { it.read } + outbox.filter { it.id == null || it.id !in shown }.map { SteerLine(it.text, it.id) }
}

/** The message that carries what was never read, once the turn is over: every waiting line, in order, one per line. Null when none waits. */
fun nextMessage(waiting: List<SteerLine>): String? = waiting.joinToString("\n") { it.text }.takeIf { it.isNotBlank() }

/**
 * What the person wrote while agents work and no agent has read yet, above the bar (as Claude Code shows its queue): quiet
 * lines with the mark of turning aside. A tap takes them all back into the bar to change; clearing the bar drops them.
 */
@Composable
internal fun QueuedLines(lines: List<SteerLine>, onEdit: () -> Unit, modifier: Modifier = Modifier) {
  if (lines.isEmpty()) return
  val colors = MaterialTheme.colorScheme
  val edit = stringResource(R.string.queued_edit)
  Column(
    modifier.fillMaxWidth().heightIn(min = 40.dp).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onEdit)
      .semantics { onClick(edit) { onEdit(); true } }.padding(horizontal = 12.dp, vertical = 8.dp).testTag("queued"),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    lines.forEach { line ->
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        lucide("corner-down-right")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.outline) }
        FadingText(line.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      }
    }
    Text(stringResource(R.string.queued_hint), Modifier.padding(start = 22.dp), style = MaterialTheme.typography.labelSmall, color = colors.outline)
  }
}
