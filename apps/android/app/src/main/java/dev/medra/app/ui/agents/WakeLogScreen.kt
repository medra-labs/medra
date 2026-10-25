package dev.medra.app.ui.agents

import dev.medra.app.ui.actions.TopBack
import dev.medra.app.ui.actions.TopBackScreen
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.FlowRow
import dev.medra.app.data.WakeCorrect
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.AwayClient
import dev.medra.app.data.AwayEntry
import dev.medra.app.data.Wake
import dev.medra.app.ui.home.awayAvatar
import dev.medra.app.ui.home.awayTone
import dev.medra.app.settings.AvatarState
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.EmptyState
import dev.medra.app.ui.render.toneColor
import kotlinx.coroutines.delay

/**
 * Every wake, newest first: which routine, what woke it, when, and what it did or why it did not start. A wake that ran
 * opens its conversation. [agentId] narrows it to one agent; null shows them all.
 */
@Composable
fun WakeLogScreen(agentId: String?, onBack: () -> Unit, onOpen: (Wake) -> Unit, modifier: Modifier = Modifier, onOpenEntry: (AwayEntry) -> Unit = {}) {
  val viewModel: WakeLogViewModel = viewModel(key = "wakes:$agentId") {
    WakeLogViewModel(agentId, away = { AwayClient().block(java.util.Locale.getDefault().toLanguageTag()) })
  }
  val state by viewModel.state.collectAsStateWithLifecycle()
  // Read again only while it is in front: not with Medra in the background or the screen off.
  val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
  val poll = remember { AgentsSettings().wakeLogPollMillis }
  LaunchedEffect(viewModel, lifecycle) {
    lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
      while (true) {
        delay(poll)
        viewModel.load()
      }
    }
  }
  WakeLog(state, agentId, onBack, onOpen, modifier, onOpenEntry, onCorrect = { wake, to -> viewModel.correct(wake.id, to).await() != null })
}

@Composable
internal fun WakeLog(
  state: WakeLogState,
  agentId: String?,
  onBack: () -> Unit,
  onOpen: (Wake) -> Unit,
  modifier: Modifier = Modifier,
  onOpenEntry: (AwayEntry) -> Unit = {},
  /** "Not for this agent" (null) or "send it to" an agent, on a wake the router caused. True when the server took it. */
  onCorrect: suspend (Wake, String?) -> Boolean = { _, _ -> false },
) {
  val colors = MaterialTheme.colorScheme
  LazyColumn(modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    item(key = "head", contentType = "head") {
      Column {
        TopBack(TopBackScreen.WakeLog, onBack, Modifier.padding(top = 8.dp))
        val title = if (agentId != null) stringResource(R.string.wake_log_of, state.agent?.name ?: agentId) else stringResource(R.string.wake_log)
        Text(title, Modifier.padding(start = 8.dp, top = 8.dp, bottom = 12.dp), style = MaterialTheme.typography.headlineMedium)
      }
    }
    // What the home's "while you were away" block showed and the person has seen stays reachable here.
    if (state.earlier.isNotEmpty()) {
      item(key = "earlier-head", contentType = "label") {
        Text(stringResource(R.string.away_earlier), Modifier.padding(start = 8.dp, top = 4.dp, bottom = 2.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
      }
      items(state.earlier, key = { "earlier-${it.id}" }, contentType = { "earlier" }) { entry -> EarlierRow(entry, onOpenEntry) }
      item(key = "earlier-end", contentType = "label") { Box(Modifier.size(8.dp)) }
    }
    val wakes = state.wakes
    if (wakes != null && wakes.isEmpty()) {
      item(key = "empty", contentType = "empty") { EmptyState(stringResource(R.string.wake_log_empty), icon = "history", description = stringResource(R.string.wake_log_empty_hint)) }
    }
    if (wakes == null && !state.loading) {
      item(key = "unreachable", contentType = "empty") { EmptyState(stringResource(R.string.routines_unreachable), icon = "cloud-off") }
    }
    items(wakes.orEmpty(), key = { it.id }, contentType = { "wake" }) { wake -> WakeRow(wake, onOpen, onCorrect) }
  }
}

/**
 * What a wake the router caused offers: "not for this agent", and "send it to…", which shows the person's other agents to
 * pick from. Once corrected, the line the server read back: whether the same notification would now go where they said.
 */
@Composable
private fun CorrectRow(correct: WakeCorrect, onCorrect: suspend (String?) -> Boolean) {
  val done = correct.done
  if (done != null) {
    Meta(stringResource(if (done.fixed) R.string.wake_correct_fixed else R.string.wake_correct_not_fixed))
    return
  }
  val scope = rememberCoroutineScope()
  var busy by remember { mutableStateOf(false) }
  var failed by remember { mutableStateOf(false) }
  var choosing by remember { mutableStateOf(false) }
  fun send(to: String?) {
    busy = true
    scope.launch { failed = !onCorrect(to); busy = false; choosing = false }
  }
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      MedraButton(onClick = { send(null) }, label = stringResource(R.string.wake_correct_not_for), icon = "x", variant = ButtonVariant.Ghost, size = ButtonSize.Sm, enabled = !busy)
      if (correct.others.isNotEmpty()) {
        MedraButton(onClick = { choosing = !choosing }, label = stringResource(R.string.wake_correct_send), icon = "forward", variant = ButtonVariant.Ghost, size = ButtonSize.Sm, enabled = !busy)
      }
    }
    if (choosing) {
      FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        correct.others.forEach { other ->
          MedraButton(onClick = { send(other.id) }, label = other.name.ifBlank { other.id }, variant = ButtonVariant.Tonal, size = ButtonSize.Sm, enabled = !busy)
        }
      }
    }
    if (failed) Text(stringResource(R.string.wake_correct_failed), style = MaterialTheme.typography.bodySmall, color = toneColor(Tone.Danger))
  }
}

/** One wake: the agent's avatar in the state the wake left it, the routine and when, what woke it, and how it went. */
@Composable
private fun WakeRow(wake: Wake, onOpen: (Wake) -> Unit, onCorrect: suspend (Wake, String?) -> Boolean) {
  val colors = MaterialTheme.colorScheme
  val state = when (wake.outcome) {
    "waiting" -> AvatarState.Waiting
    "running" -> AvatarState.Working
    "error", "interrupted" -> AvatarState.Blocked
    "skipped" -> AvatarState.Idle
    else -> AvatarState.Done
  }
  val outcome = when (wake.outcome) {
    "waiting" -> toneColor(Tone.Warn)
    "error", "interrupted" -> toneColor(Tone.Danger)
    "skipped" -> colors.onSurfaceVariant
    else -> colors.onSurface
  }
  Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).pressTone(RoundedCornerShape(18.dp), enabled = wake.ran, role = Role.Button) { onOpen(wake) }
      .padding(horizontal = 10.dp, vertical = 10.dp).alpha(if (wake.ran) 1f else 0.7f),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    AgentAvatar(wake.agent, wake.agentIcon, state, LocalAvatarSettings.current.lineDp.dp + 8.dp)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        FadingText(wake.name.ifBlank { wake.routine }, Modifier.weight(1f), MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
        Meta(whenText(wake.at))
      }
      // One line for how it went, one for what woke it and what it did; the run itself is a tap away.
      FadingText(outcomeText(wake), style = MaterialTheme.typography.bodyMedium, color = outcome)
      FadingText((listOf(triggerText(wake.trigger)) + wake.did).joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
      val features by dev.medra.app.features.Features.states.collectAsState()
      wake.correct?.takeIf { dev.medra.app.features.pieceOn(dev.medra.app.features.PhonePiece.RouterCorrections, features) }?.let { c -> CorrectRow(c) { to -> onCorrect(wake, to) } }
    }
  }
}

/** An entry the home's block showed and the person saw: its agent in the state it was left in, what and when, and its line. */
@Composable
private fun EarlierRow(entry: AwayEntry, onOpen: (AwayEntry) -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).pressTone(RoundedCornerShape(18.dp), role = Role.Button) { onOpen(entry) }
      .padding(horizontal = 10.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    AgentAvatar(entry.agent, entry.agentIcon, awayAvatar(entry), LocalAvatarSettings.current.lineDp.dp + 4.dp)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        FadingText(entry.title.ifBlank { entry.agentName ?: entry.agent }, Modifier.weight(1f), MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
        Meta(whenText(entry.at))
      }
      FadingText(entry.line, style = MaterialTheme.typography.bodyMedium, color = awayTone(entry)?.let { toneColor(it) } ?: colors.onSurfaceVariant)
    }
  }
}
