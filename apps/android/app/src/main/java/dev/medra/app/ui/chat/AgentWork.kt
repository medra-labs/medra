package dev.medra.app.ui.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import kotlinx.coroutines.delay
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.settings.AvatarState
import dev.medra.app.ui.agents.AgentAvatar
import dev.medra.app.ui.feedback.StatusText
import dev.medra.app.ui.feedback.TimelineItem
import dev.medra.app.ui.motion.Disclosure
import dev.medra.app.ui.motion.EaseEmphasized
import dev.medra.app.ui.motion.LocalContainerMotion
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.tweenOrSnap
import dev.medra.app.ui.render.lucide

/** The avatar's state for an agent's block: it works while its step does, and greys when it could not finish. */
internal fun helperAvatar(step: ChatStep): AvatarState = when (step.state) {
  StepState.Working -> AvatarState.Working
  StepState.Error -> AvatarState.Blocked
  StepState.Done -> AvatarState.Idle
}

/** What an agent's block says under its name: what it is doing while it works, then the first line it answered. */
internal fun helperLine(step: ChatStep, max: Int = 80): String {
  val line = if (step.state == StepState.Working) step.children.lastOrNull { it.helper == null && it.state == StepState.Working }?.label ?: step.label
  else step.said.ifBlank { step.label }
  return if (line.length <= max) line else line.take(max).substringBeforeLast(" ").trimEnd(',', ' ') + "…"
}

/**
 * Another of the person's agents working in the turn, nested in it (docs/DESIGN.md, Conversation: a helper that speaks gets a
 * small name tag with its own icon above its text). Its avatar in its state and its name, then what it is doing (a
 * shimmering line) or, once done, the first line it answered. Its own steps open under it, and an agent it asked in turn
 * is a block of its own inside.
 */
@Composable
internal fun HelperBlock(step: ChatStep, modifier: Modifier = Modifier) {
  val helper = step.helper ?: return
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val working = step.state == StepState.Working
  val inner = step.children.filter { it.helper != null }
  val own = finishedSteps(step.children).filter { it.helper == null }
  var open by rememberSaveable(step.run) { mutableStateOf(false) }
  val turn by animateFloatAsState(if (open) 90f else 0f, motion.tweenOrSnap(LocalContainerMotion.current.disclosureOpenMillis, 0, EaseEmphasized), label = "helper chevron")
  val canOpen = !working && own.isNotEmpty()
  Column(modifier.fillMaxWidth().testTag("helper-${helper.id}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(
      Modifier.heightIn(min = 32.dp).let { if (canOpen) it.pressTone(RoundedCornerShape(8.dp), role = Role.Button) { open = !open } else it },
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      AgentAvatar(helper.id, helper.icon, helperAvatar(step), 20.dp)
      Text(helper.name, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium), color = colors.onSurface)
      if (canOpen) {
        Text(stringResource(R.string.steps_nested, own.size), style = MaterialTheme.typography.bodySmall, color = colors.outline)
        lucide("chevron-right")?.let { Icon(it, null, Modifier.size(12.dp).rotate(turn), tint = colors.outline) }
      }
    }
    Column(Modifier.padding(start = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      val line = helperLine(step)
      if (working) StatusText(line, working = true, style = MaterialTheme.typography.bodyMedium)
      else Text(line, style = MaterialTheme.typography.bodyMedium, color = if (step.state == StepState.Error) colors.error else colors.onSurfaceVariant)
      inner.forEach { HelperBlock(it) }
      Disclosure(open && canOpen) {
        Column(Modifier.padding(top = 2.dp)) {
          own.forEachIndexed { i, child -> TimelineItem(last = i == own.lastIndex) { StepLine(child) } }
        }
      }
    }
  }
}

/**
 * What the person said to steer the turn while it worked: small lines on their side, under their message, each with the
 * turn-aside mark. They stay with the conversation, as the log keeps them.
 */
@Composable
internal fun SteerLines(steers: List<String>, modifier: Modifier = Modifier) {
  if (steers.isEmpty()) return
  val colors = MaterialTheme.colorScheme
  Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
    steers.forEach { line ->
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        lucide("corner-down-right")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.outline) }
        Text(line, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
      }
    }
  }
}

/**
 * The quiet way to steer a turn while it works, by its working line: the nudges the agent offers, as chips (one already
 * sent takes the chosen tone), and "Steer", which opens a tray in place to write one line. Sending it closes the tray;
 * the line shows under the person's message once the server has it. Stopping stays the bar's button.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SteerControl(nudges: List<String>, sent: List<String>, onSteer: (String) -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  var writing by rememberSaveable { mutableStateOf(false) }
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
      nudges.forEach { label ->
        val chosen = label in sent
        val ground by animateColorAsState(if (chosen) colors.primary else colors.surfaceContainer, motion.press(), label = "nudge tone")
        val ink by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurface, motion.press(), label = "nudge ink")
        Text(
          label,
          style = MaterialTheme.typography.labelLarge,
          color = ink,
          modifier = Modifier.clip(CircleShape).background(ground, CircleShape).semantics { selected = chosen }
            .pressTone(CircleShape, enabled = !chosen, role = Role.Button) { onSteer(label) }.padding(horizontal = 14.dp, vertical = 8.dp),
        )
      }
      if (!writing) {
        val label = stringResource(R.string.steer)
        Row(
          Modifier.heightIn(min = 36.dp).clip(CircleShape).pressTone(CircleShape, role = Role.Button) { writing = true }.padding(horizontal = 8.dp).semantics { contentDescription = label },
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          lucide("corner-down-right")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant) }
          Text(label, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        }
      }
    }
    Disclosure(writing) { SteerTray(onSend = { onSteer(it); writing = false }, onClose = { writing = false }) }
  }
}

/** The tray a steering line is written in: one line, sent with the keyboard's send or the arrow beside it. */
@Composable
private fun SteerTray(onSend: (String) -> Unit, onClose: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  var text by rememberSaveable { mutableStateOf("") }
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val tray by animateColorAsState(if (focused) colors.surfaceContainerHigh else colors.surfaceContainer, motion.press(), label = "steer tray")
  val focus = remember { FocusRequester() }
  val sight = remember { BringIntoViewRequester() }
  LaunchedEffect(Unit) {
    runCatching { focus.requestFocus() }
    // The tray opens at the end of the thread and the keyboard comes up under it: it is brought into sight once both moved.
    repeat(2) { delay(350); runCatching { sight.bringIntoView() } }
  }
  val send = { if (text.isNotBlank()) onSend(text.trim()) }
  Row(Modifier.fillMaxWidth().bringIntoViewRequester(sight).background(tray, RoundedCornerShape(20.dp)).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
      if (text.isEmpty()) Text(stringResource(R.string.steer_hint), style = MaterialTheme.typography.bodyMedium, color = colors.outline)
      BasicTextField(
        text,
        { text = it.replace('\n', ' ') },
        Modifier.fillMaxWidth().focusRequester(focus).testTag("steer-field"),
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.onSurface),
        singleLine = true,
        interactionSource = source,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { send() }),
      )
    }
    val close = stringResource(R.string.steer_cancel)
    val go = stringResource(R.string.steer_send)
    Box(Modifier.size(40.dp).clip(CircleShape).pressTone(CircleShape, onClick = onClose).semantics { contentDescription = close }, contentAlignment = Alignment.Center) {
      lucide("x")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
    }
    Box(Modifier.size(40.dp).clip(CircleShape).pressTone(CircleShape, enabled = text.isNotBlank(), onClick = send).semantics { contentDescription = go }, contentAlignment = Alignment.Center) {
      lucide("arrow-up")?.let { Icon(it, null, Modifier.size(18.dp), tint = if (text.isNotBlank()) colors.onSurface else colors.outline) }
    }
  }
}
