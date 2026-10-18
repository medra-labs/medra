package dev.medra.app.ui.agents

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.data.Agent
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.LocalOpenMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.close
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.timeline
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.AnimatedList
import dev.medra.app.ui.feedback.FirstLoad
import dev.medra.app.ui.feedback.Skeleton
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.render.rich.EmptyState
import dev.medra.app.ui.render.rich.MedraAvatar
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Everything running for you, in one list. A row opens in place with what can be done to it. */
@Composable
fun AgentsScreen(onTalk: (String) -> Unit, modifier: Modifier = Modifier) {
  val viewModel: AgentsViewModel = viewModel { AgentsViewModel() }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val scroll = rememberScrollState()
  Column(modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.agents), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 12.dp, top = 24.dp, bottom = 8.dp))
    if (state.agents == null) {
      // Nothing to show yet: the first load holds the shape of the rows to come, and a failed one says so.
      FirstLoad(loading = state.loading, placeholder = { AgentsSkeleton() }) {
        EmptyState(stringResource(R.string.agents_unreachable), Modifier.clickable { viewModel.load() }, icon = "cloud-off", description = stringResource(R.string.agents_unreachable_hint))
      }
    } else {
      AnimatedList(
        state.yours,
        key = { it.id },
        spacing = 8.dp,
        empty = if (state.offers.isEmpty()) ({ EmptyState(stringResource(R.string.agents_empty), icon = "bot", description = stringResource(R.string.agents_empty_hint)) }) else null,
      ) { agent ->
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
      if (state.offers.isNotEmpty()) Meta(stringResource(R.string.agents_offers), Modifier.padding(start = 12.dp, top = 16.dp))
      // An offer that is hired leaves here and comes in above as one of yours.
      AnimatedList(state.offers, key = { it.id }, spacing = 8.dp) { offer -> OfferRow(offer) { viewModel.hire(offer.id) } }
    }
  }
}

/** The shape of the rows that will come: a round face and two lines, as an agent row has them. */
@Composable
private fun AgentsSkeleton() {
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    repeat(3) {
      Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Skeleton(Modifier.size(48.dp), circle = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Skeleton(Modifier.fillMaxWidth(0.4f).height(16.dp))
          Skeleton(Modifier.fillMaxWidth(0.65f).height(13.dp))
        }
      }
    }
  }
}

@Composable
private fun Face(agent: Agent) {
  MedraAvatar(agent.icon, agent.name, 48.dp, tone = MaterialTheme.colorScheme.surface)
}

/** The end of the term as plain text, such as "until 31 Oct". */
@Composable
private fun until(ends: String?): String? =
  ends?.let { runCatching { LocalDate.parse(it).format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())) }.getOrNull() }?.let { stringResource(R.string.agent_until, it) }

/**
 * A row that opens inside its own card: the card takes the surface tone and grows, the actions arrive after it, and on
 * closing they leave before it folds back. Asking whether to let go swaps the actions for the question in the same card.
 */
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
  val motion = LocalMotion.current
  val look = LocalOpenMotion.current
  val t = look.timeline(motion)
  val line = listOfNotNull(agent.role.ifBlank { null }, until(agent.ends), if (agent.paused) stringResource(R.string.agent_paused_label) else null).joinToString(" · ")
  val surface by animateColorAsState(if (open) colors.surfaceVariant else colors.surfaceVariant.copy(alpha = 0f), if (open) motion.open() else motion.close(), label = "card")
  val card = RoundedCornerShape(22.dp)
  Column(Modifier.fillMaxWidth().animateContentSize(if (open) motion.open() else motion.close()).clip(card).drawBehind { drawRect(surface) }.padding(horizontal = 12.dp, vertical = 4.dp)) {
    // A paused agent is shown dimmed and in words, not with a ring or a badge.
    Row(Modifier.fillMaxWidth().alpha(if (agent.paused) 0.55f else 1f).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onToggle).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Face(agent)
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FadingText(agent.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
        if (line.isNotBlank()) FadingText(line, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    // The size is the card's to animate, so the actions only fade: after the card on opening, before it on closing.
    AnimatedVisibility(open, enter = fadeIn(tween(t.contentOpen, t.contentDelay, MedraEase)), exit = fadeOut(tween(t.contentLeave, easing = MedraEase))) {
      AnimatedContent(
        letting,
        transitionSpec = { fadeIn(tween(t.contentOpen, t.contentLeave, MedraEase)) togetherWith fadeOut(tween(t.contentLeave, easing = MedraEase)) using SizeTransform(clip = false) { _, _ -> snap() } },
        label = "adjust",
      ) { asking ->
        if (asking) {
          Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.agent_let_go_confirm, agent.name), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Answer(stringResource(R.string.let_go), colors.primary, colors.onPrimary, onLetGo)
              Answer(stringResource(R.string.keep), colors.surfaceContainer, colors.onSurface) { onAskToLetGo(false) }
            }
          }
        } else {
          FlowRow(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!agent.paused) Answer(stringResource(R.string.talk), colors.primary, colors.onPrimary, onTalk)
            if (!agent.core) {
              Answer(stringResource(if (agent.paused) R.string.resume else R.string.pause), colors.surfaceContainer, colors.onSurface, if (agent.paused) onResume else onPause)
              Answer(stringResource(R.string.let_go), colors.surfaceContainer, colors.onSurface) { onAskToLetGo(true) }
            }
          }
        }
      }
    }
  }
}

/** An answer button whose press is a tone change on the shared press time, 48 dp tall so a thumb finds it. */
@Composable
private fun Answer(label: String, fill: Color, ink: Color, onClick: () -> Unit) {
  Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).background(fill).pressTone(CircleShape, onClick = onClick).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
    Text(label, style = MaterialTheme.typography.labelLarge, color = ink)
  }
}

/** An agent that could be hired: one action, which hires it where it is. */
@Composable
private fun OfferRow(agent: Agent, onHire: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Face(agent)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      FadingText(agent.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
      if (agent.role.isNotBlank()) FadingText(agent.role, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Answer(stringResource(R.string.hire), colors.surfaceContainer, colors.onSurface, onHire)
  }
}
