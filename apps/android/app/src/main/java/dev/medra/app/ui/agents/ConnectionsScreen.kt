package dev.medra.app.ui.agents

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.Agent
import dev.medra.app.data.Connector
import dev.medra.app.ui.actions.ActionButton
import dev.medra.app.ui.actions.ActionVariant
import dev.medra.app.ui.actions.MedraSwitch
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.AnimatedList
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.LocalOpenMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.close
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.timeline
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.EmptyState
import dev.medra.app.ui.render.toneColor
import kotlinx.coroutines.delay

/** How often the screen reads the connectors again while one is starting. */
private const val SETTLE_MILLIS = 2_000L

/**
 * The person's connections: outside services whose tools their agents can use. Each is a card with its state and an on
 * switch; a tap opens it in place with the tools it brings, which agents may use it and how to connect it. Opened from an
 * agent's card ([agentId]), the ones given to that agent come first. Secrets are never typed here: they live on the server.
 */
@Composable
fun ConnectionsScreen(agentId: String?, onBack: () -> Unit, modifier: Modifier = Modifier, api: ConnectorsApi? = null) {
  val viewModel: ConnectionsViewModel = viewModel(key = "connections:$agentId") { ConnectionsViewModel(agentId, api ?: ConnectorsApi.of()) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val colors = MaterialTheme.colorScheme
  val scroll = rememberScrollState()
  val connectors = state.connectors
  // A connector that is starting settles in a few seconds: read again until none is.
  LaunchedEffect(connectors) {
    if (viewModel.settling) {
      delay(SETTLE_MILLIS)
      viewModel.load()
    }
  }
  val agent = state.agents.firstOrNull { it.id == agentId }
  Column(modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      val back = stringResource(R.string.back)
      Box(Modifier.size(48.dp).pressTone(RoundedCornerShape(24.dp), onClick = onBack).semantics { contentDescription = back }, contentAlignment = Alignment.Center) {
        lucide("arrow-left")?.let { Icon(it, null, Modifier.size(22.dp), tint = colors.onSurface) }
      }
    }
    Row(Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      agent?.let { AgentAvatar(it, LocalAvatarSettings.current.cardDp.dp) }
      Text(stringResource(R.string.connections), style = MaterialTheme.typography.headlineMedium)
    }
    val hint = agent?.let { stringResource(R.string.connections_hint_agent, it.name) } ?: stringResource(R.string.connections_hint)
    Text(hint, Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    if (connectors == null && !state.loading) EmptyState(stringResource(R.string.connections_unreachable), icon = "cloud-off")
    if (connectors != null && connectors.isEmpty()) {
      EmptyState(stringResource(R.string.connections_empty), icon = "plug", description = stringResource(R.string.connections_empty_hint))
    }
    AnimatedList(connectors.orEmpty(), key = { it.name }, spacing = 8.dp) { connector ->
      ConnectorCard(
        connector,
        agents = state.agents,
        forAgent = agent,
        open = state.open == connector.name,
        onToggle = { viewModel.toggle(connector.name) },
        onEnabled = { viewModel.setEnabled(connector.name, it) },
        onAgent = { id, on -> viewModel.setAgent(connector.name, id, on) },
        onRetry = { viewModel.reconnect(connector.name).await() },
      )
    }
    if (state.failed) Meta(stringResource(R.string.connector_change_failed), Modifier.padding(start = 8.dp), color = toneColor(Tone.Danger))
    Box(Modifier.height(24.dp))
  }
}

/** The words for a connector's state, and the outcome tone it takes: ok when connected, danger when it fails, grey otherwise. */
@Composable
private fun stateLine(connector: Connector): Pair<String, androidx.compose.ui.graphics.Color> {
  val grey = MaterialTheme.colorScheme.onSurfaceVariant
  return when {
    !connector.enabled -> stringResource(R.string.connector_state_off) to grey
    connector.connected -> stringResource(R.string.connector_state_connected) to toneColor(Tone.Ok)
    connector.failed -> stringResource(R.string.connector_state_failed) to toneColor(Tone.Danger)
    else -> stringResource(R.string.connector_state_connecting) to grey
  }
}

@Composable
private fun ConnectorCard(
  connector: Connector,
  agents: List<Agent>,
  forAgent: Agent?,
  open: Boolean,
  onToggle: () -> Unit,
  onEnabled: (Boolean) -> Unit,
  onAgent: (String, Boolean) -> Unit,
  onRetry: suspend () -> Boolean,
) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val t = LocalOpenMotion.current.timeline(motion)
  Column(
    Modifier.fillMaxWidth().animateContentSize(if (open) motion.open() else motion.close()).clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(14.dp).testTag("connector-${connector.name}"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Column(
        Modifier.weight(1f).alpha(if (connector.enabled) 1f else 0.55f).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onToggle).padding(horizontal = 4.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        FadingText(connector.title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
        val (said, tone) = stateLine(connector)
        val count = if (connector.tools.isNotEmpty()) " · " + pluralStringResource(R.plurals.connector_tool_count, connector.tools.size, connector.tools.size) else ""
        Meta(said + count, color = tone)
      }
      // From an agent's card the switch says whether that agent may use it; from settings, whether it is on at all.
      val given = forAgent != null && connector.enabled && forAgent.id in connector.agents
      MedraSwitch(
        if (forAgent != null) given else connector.enabled,
        { on -> if (forAgent != null) { if (on && !connector.enabled) onEnabled(true); onAgent(forAgent.id, on) } else onEnabled(on) },
        Modifier.testTag("connector-switch-${connector.name}").semantics { contentDescription = connector.title },
      )
    }
    // Why it does not connect, once: a secret the server lacks is said in the person's words, anything else as the server said it.
    if (connector.enabled && connector.missing.isNotEmpty()) {
      Meta(stringResource(R.string.connector_missing, connector.missing.joinToString(", ")), Modifier.padding(horizontal = 4.dp), color = toneColor(Tone.Danger))
    } else if (connector.enabled && connector.failed) {
      connector.error?.let { Meta(it, Modifier.padding(horizontal = 4.dp), color = toneColor(Tone.Danger)) }
    }
    if (!open) {
      val names = agents.filter { it.id in connector.agents }.map { it.name }
      Meta(if (names.isEmpty()) stringResource(R.string.connector_agents_none) else stringResource(R.string.connector_used_by, names.joinToString(", ")), Modifier.padding(horizontal = 4.dp))
    }
    AnimatedVisibility(open, enter = fadeIn(tween(t.contentOpen, t.contentDelay, MedraEase)), exit = fadeOut(tween(t.contentLeave, easing = MedraEase))) {
      Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Meta(stringResource(R.string.connector_tools))
          if (connector.tools.isEmpty()) Text(stringResource(R.string.connector_no_tools), style = MaterialTheme.typography.bodyMedium)
          connector.tools.forEach { tool ->
            Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
              Text(tool.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
              Meta(stringResource(if (tool.effect == "read") R.string.connector_tool_reads else R.string.connector_tool_asks))
            }
          }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Meta(stringResource(R.string.connector_agents))
          FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            agents.forEach { agent -> AgentChip(agent.name, agent.id in connector.agents) { onAgent(agent.id, it) } }
          }
        }
        if (forAgent != null) MedraSwitch(connector.enabled, onEnabled, label = stringResource(R.string.connector_on), modifier = Modifier.testTag("connector-on-${connector.name}"))
        if (connector.enabled && connector.failed) {
          ActionButton(
            label = stringResource(R.string.connector_retry),
            workingLabel = stringResource(R.string.connector_retrying),
            doneLabel = stringResource(R.string.connector_retried),
            errorLabel = stringResource(R.string.connector_retry_failed),
            icon = "refresh-cw",
            variant = ActionVariant.Ghost,
            action = onRetry,
          )
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Meta(stringResource(R.string.connector_how))
          Text(stringResource(howTo(connector.kind)), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
      }
    }
  }
}

/** The short guide for each kind of connector the server knows; any other kind gets the general one. */
fun howTo(kind: String): Int =
  when (kind) {
    "google_calendar" -> R.string.connector_how_google_calendar
    "home_assistant" -> R.string.connector_how_home_assistant
    else -> R.string.connector_how_other
  }

/** One agent that can be given the connector: chosen is the fill tone, as a choice is elsewhere. */
@Composable
private fun AgentChip(label: String, chosen: Boolean, onChange: (Boolean) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val fill by animateColorAsState(if (chosen) colors.primary else colors.surfaceContainer, LocalMotion.current.open(), label = "chip")
  val ink by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurfaceVariant, LocalMotion.current.open(), label = "chipInk")
  Box(
    Modifier.height(34.dp).clip(CircleShape).background(fill).toggleable(chosen, role = Role.Checkbox, onValueChange = onChange).padding(horizontal = 14.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(label, style = MaterialTheme.typography.labelLarge, color = ink)
  }
}
