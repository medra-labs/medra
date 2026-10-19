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
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.SoftText
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.delay
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue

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
 * Who is talking, at the top of a conversation: the back arrow, the agent's avatar in the state of the conversation, the
 * conversation's [title] and under it the agent's name. Done smiles for [AvatarSettings.doneHoldMillis] and then rests.
 * The title changes softly when a better one arrives. While [renaming], it is a tray to type the new name into, in its
 * own place: Done or leaving the field keeps the name, Back leaves it as it was.
 */
@Composable
internal fun ChatHeaderFace(
  face: Agent,
  turns: List<ChatTurn>,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  title: String? = null,
  renaming: Boolean = false,
  onRename: (String) -> Unit = {},
  onRenameEnd: () -> Unit = {},
) {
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
      val named = title ?: stringResource(R.string.new_conversation)
      val style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
      if (renaming) RenameTray(title.orEmpty().removeSuffix("…"), style, onRename, onRenameEnd)
      else SoftText(named, style, Modifier.fillMaxWidth().semantics { heading() })
      Text(face.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
  }
}

/**
 * The title as a tray to type into, where the title was: the words keep their place and the tray's tone grows round them.
 * Everything is chosen at first, so typing replaces it.
 */
@Composable
private fun RenameTray(current: String, style: TextStyle, onRename: (String) -> Unit, onEnd: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  var value by remember { mutableStateOf(TextFieldValue(current, TextRange(0, current.length))) }
  val focus = remember { FocusRequester() }
  var focused by remember { mutableStateOf(false) }
  var done by remember { mutableStateOf(false) }
  val label = stringResource(R.string.conversation_name)
  fun finish(keep: Boolean) {
    if (done) return
    done = true
    if (keep && value.text.isNotBlank() && value.text.trim() != current) onRename(value.text)
    onEnd()
  }
  BackHandler { finish(keep = false) }
  var shown by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) {
    shown = true
    focus.requestFocus()
  }
  val tone by animateColorAsState(colors.surfaceVariant.copy(alpha = if (shown) 1f else 0f), if (motion.reduced) snap() else tween(motion.pressMillis), label = "tray")
  BasicTextField(
    value = value,
    onValueChange = { value = it },
    singleLine = true,
    textStyle = style.merge(TextStyle(color = colors.onSurface)),
    cursorBrush = SolidColor(colors.onSurface),
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
    keyboardActions = KeyboardActions(onDone = { finish(keep = true) }),
    modifier = Modifier.fillMaxWidth().offset(x = (-8).dp).background(tone, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp)
      .focusRequester(focus)
      .onFocusChanged { if (focused && !it.isFocused) finish(keep = true); focused = it.isFocused }
      .semantics { contentDescription = label },
  )
}
