package dev.medra.app.ui.agents

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.data.Agent
import dev.medra.app.ui.components.AnswerButton
import dev.medra.app.ui.components.TwoAnswers
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Everything running for you, in one list. A row opens in place with what can be done to it. */
@Composable
fun AgentsScreen(onTalk: (String) -> Unit, modifier: Modifier = Modifier) {
  val viewModel: AgentsViewModel = viewModel { AgentsViewModel() }
  val state by viewModel.state.collectAsStateWithLifecycle()
  Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.agents), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 12.dp, top = 24.dp, bottom = 8.dp))
    if (state.agents == null) {
      if (!state.loading) Text(stringResource(R.string.agents_unreachable), Modifier.padding(horizontal = 12.dp).heightIn(min = 48.dp).clickable { viewModel.load() }, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
    } else {
      state.yours.forEach { agent ->
        AgentRow(
          agent,
          open = state.open == agent.id,
          letting = state.letting == agent.id,
          onToggle = { viewModel.toggle(agent.id) },
          onTalk = { onTalk(agent.id) },
          onPause = { viewModel.pause(agent.id) },
          onResume = { viewModel.resume(agent.id) },
          onAskToLetGo = { viewModel.askToLetGo(if (it) agent.id else null) },
          onLetGo = { viewModel.release(agent.id) },
        )
      }
      if (state.failed) Meta(stringResource(R.string.agent_action_failed), color = MaterialTheme.colorScheme.error)
      if (state.offers.isNotEmpty()) {
        Meta(stringResource(R.string.agents_offers), Modifier.padding(start = 12.dp, top = 16.dp))
        state.offers.forEach { offer -> OfferRow(offer) { viewModel.hire(offer.id) } }
      }
    }
  }
}

@Composable
private fun Face(agent: Agent) {
  Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.surface, CircleShape), contentAlignment = Alignment.Center) {
    lucide(agent.icon)?.let { Icon(it, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}

/** The end of the term as plain text, such as "until 31 Oct". */
@Composable
private fun until(ends: String?): String? =
  ends?.let { runCatching { LocalDate.parse(it).format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())) }.getOrNull() }?.let { stringResource(R.string.agent_until, it) }

@Composable
private fun AgentRow(
  agent: Agent,
  open: Boolean,
  letting: Boolean,
  onToggle: () -> Unit,
  onTalk: () -> Unit,
  onPause: () -> Unit,
  onResume: () -> Unit,
  onAskToLetGo: (Boolean) -> Unit,
  onLetGo: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val line = listOfNotNull(agent.role.ifBlank { null }, until(agent.ends), if (agent.paused) stringResource(R.string.agent_paused_label) else null).joinToString(" · ")
  Column(Modifier.fillMaxWidth().animateContentSize().then(if (open) Modifier.background(colors.surfaceVariant, RoundedCornerShape(22.dp)) else Modifier).padding(horizontal = 12.dp, vertical = 4.dp)) {
    // A paused agent is shown dimmed and in words, not with a ring or a badge.
    Row(Modifier.fillMaxWidth().alpha(if (agent.paused) 0.55f else 1f).clickable(onClick = onToggle).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Face(agent)
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(agent.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1)
        if (line.isNotBlank()) Meta(line)
      }
    }
    if (open) {
      if (letting) {
        Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(stringResource(R.string.agent_let_go_confirm, agent.name), style = MaterialTheme.typography.bodyMedium)
          TwoAnswers(stringResource(R.string.let_go), stringResource(R.string.keep), onLetGo) { onAskToLetGo(false) }
        }
      } else {
        FlowRow(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          if (!agent.paused) AnswerButton(stringResource(R.string.talk), colors.primary, colors.onPrimary, onTalk)
          if (!agent.core) {
            AnswerButton(stringResource(if (agent.paused) R.string.resume else R.string.pause), colors.surfaceContainer, colors.onSurface, if (agent.paused) onResume else onPause)
            AnswerButton(stringResource(R.string.let_go), colors.surfaceContainer, colors.onSurface) { onAskToLetGo(true) }
          }
        }
      }
    }
  }
}

/** An agent that could be hired: one action, which hires it where it is. */
@Composable
private fun OfferRow(agent: Agent, onHire: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Face(agent)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(agent.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1)
      if (agent.role.isNotBlank()) Meta(agent.role)
    }
    AnswerButton(stringResource(R.string.hire), colors.surfaceContainer, colors.onSurface, onHire)
  }
}
