package dev.medra.app.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.Agent
import dev.medra.app.settings.AvatarSettings
import dev.medra.app.settings.AvatarState
import dev.medra.app.ui.agents.AgentAvatar
import dev.medra.app.ui.agents.LocalAvatarSettings
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.delay

/**
 * What the avatar of a conversation shows, from its last turn. A conversation knows more than the list of agents: whether
 * the answer has not started yet (thinking), is being written or using a tool (working), waits on a question to the person
 * (waiting), could not go on (blocked) or arrived whole (done).
 */
fun chatAvatarState(last: ChatTurn?, paused: Boolean, settings: AvatarSettings = AvatarSettings()): AvatarState = when {
  paused -> settings.pausedAs
  last == null -> AvatarState.Idle
  last.failure != null -> AvatarState.Blocked
  last.working && last.asking != null -> AvatarState.Waiting
  last.working && (last.status != null || last.text.isNotEmpty()) -> AvatarState.Working
  last.working -> AvatarState.Thinking
  last.complete -> AvatarState.Done
  else -> AvatarState.Idle
}

/**
 * Who is talking, at the top of a conversation: the back arrow, the agent's avatar in the state of the conversation, and its
 * name. Done smiles for [AvatarSettings.doneHoldMillis] and then rests.
 */
@Composable
internal fun ChatHeaderFace(face: Agent, turns: List<ChatTurn>, onBack: () -> Unit, modifier: Modifier = Modifier) {
  val settings = LocalAvatarSettings.current
  val raw = chatAvatarState(turns.lastOrNull(), face.paused, settings)
  var rested by remember { mutableStateOf(false) }
  LaunchedEffect(raw, turns.size, settings.doneHoldMillis) {
    rested = false
    if (raw == AvatarState.Done && settings.doneHoldMillis > 0) {
      delay(settings.doneHoldMillis.toLong())
      rested = true
    }
  }
  val state = if (raw == AvatarState.Done && rested) AvatarState.Idle else raw
  Row(modifier.fillMaxWidth().alpha(if (face.paused) 0.55f else 1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    lucide("arrow-left")?.let { Icon(it, stringResource(R.string.back), Modifier.size(48.dp).clip(CircleShape).pressTone(CircleShape, onClick = onBack).padding(12.dp)) }
    AgentAvatar(face.id, face.icon, state, settings.headerDp.dp)
    Column(Modifier.weight(1f)) {
      Text(face.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1)
    }
  }
}
