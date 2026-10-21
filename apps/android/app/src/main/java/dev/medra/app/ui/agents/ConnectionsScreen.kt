package dev.medra.app.ui.agents

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.os.ConfigurationCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.Agent
import dev.medra.app.data.CatalogEntry
import dev.medra.app.data.Connector
import dev.medra.app.data.ConnectorTool
import dev.medra.app.data.SignInAnswer
import dev.medra.app.ui.actions.ActionButton
import dev.medra.app.ui.actions.ActionVariant
import dev.medra.app.ui.actions.ConfirmButton
import dev.medra.app.ui.actions.ConfirmVariant
import dev.medra.app.ui.actions.MedraSwitch
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.AnimatedList
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.Disclosure
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.LocalOpenMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.close
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.timeline
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.EmptyState
import dev.medra.app.ui.render.toneColor
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Opens Connections, at the panel to add one when given a catalog entry's id: a card in a conversation uses it. */
val LocalOpenConnections = androidx.compose.runtime.staticCompositionLocalOf<(String?) -> Unit> { {} }

/** How often the screen reads the connectors again while one is starting or a sign-in is out. */
private const val SETTLE_MILLIS = 2_000L

/**
 * Opens a sign-in page in a Custom Tab, over Medra, with the browser's own cookies and password manager. It is the Custom
 * Tabs protocol without its library: an empty session extra asks the browser for a tab; a browser without them opens the
 * page as usual. The service sends the person back to the server, whose page links back to Medra.
 */
fun openSignIn(context: Context, url: String): Boolean {
  val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
  return try {
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
  } catch (_: ActivityNotFoundException) {
    false
  }
}

/**
 * The person's connections: outside services whose tools their agents can use. Each is a card with its state and an on
 * switch; a tap opens it in place with the tools it brings (each Siempre, Preguntar or Nunca), which agents may use it and
 * how to connect it. One that needs a sign-in says so on its card, and "Iniciar sesión" opens the service in the browser;
 * the screen reads it again when the person comes back. The + in the header opens, in place, the services the server's
 * catalog offers and a field for a remote server's address. Opened from an agent's card ([agentId]), the ones given to that
 * agent come first; from a card in a conversation ([addEntry]), the panel opens at that service. Secrets are never typed here.
 */
@Composable
fun ConnectionsScreen(agentId: String?, onBack: () -> Unit, modifier: Modifier = Modifier, addEntry: String? = null, api: ConnectorsApi? = null) {
  val viewModel: ConnectionsViewModel = viewModel(key = "connections:$agentId:$addEntry") { ConnectionsViewModel(agentId, api ?: ConnectorsApi.of(), addEntry) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val colors = MaterialTheme.colorScheme
  val scroll = rememberScrollState()
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val connectors = state.connectors
  val language = (ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.getDefault()).language
  // Back from the browser after a sign-in, the screen reads what the server holds now.
  LifecycleResumeEffect(Unit) {
    viewModel.load()
    onPauseOrDispose {}
  }
  // A connector that is starting settles in a few seconds: read again until none is.
  LaunchedEffect(connectors, state.signingIn) {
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
      Spacer(Modifier.weight(1f))
      // Adding is an icon in the header, as the design asks of a screen's actions; it turns into a cross while the panel is open.
      val addLabel = stringResource(R.string.connections_add)
      Box(
        Modifier.size(48.dp).pressTone(RoundedCornerShape(24.dp)) { viewModel.setAdding(!state.adding) }.semantics { contentDescription = addLabel }.testTag("connections-add"),
        contentAlignment = Alignment.Center,
      ) {
        lucide(if (state.adding) "x" else "plus")?.let { Icon(it, null, Modifier.size(22.dp), tint = colors.onSurface) }
      }
    }
    Row(Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      agent?.let { AgentAvatar(it, LocalAvatarSettings.current.cardDp.dp) }
      Text(stringResource(R.string.connections), style = MaterialTheme.typography.headlineMedium)
    }
    val hint = agent?.let { stringResource(R.string.connections_hint_agent, it.name) } ?: stringResource(R.string.connections_hint)
    Text(hint, Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    Disclosure(state.adding) {
      AddPanel(
        state.catalog,
        open = state.addOpen,
        error = state.addError,
        language = language,
        onOpen = viewModel::openAdd,
        onAdd = { catalog, url, title, command -> viewModel.add(catalog, url, title, command).await() },
      )
    }
    if (connectors == null && !state.loading) EmptyState(stringResource(R.string.connections_unreachable), icon = "cloud-off")
    if (connectors != null && connectors.isEmpty() && !state.adding) {
      EmptyState(stringResource(R.string.connections_empty), icon = "plug", description = stringResource(R.string.connections_empty_hint))
    }
    AnimatedList(connectors.orEmpty(), key = { it.name }, spacing = 8.dp) { connector ->
      ConnectorCard(
        connector,
        agents = state.agents,
        forAgent = agent,
        open = state.open == connector.name,
        signingIn = state.signingIn == connector.name,
        signInError = state.signInError?.takeIf { it.first == connector.name }?.let { it.second ?: "" },
        onToggle = { viewModel.toggle(connector.name) },
        onEnabled = { viewModel.setEnabled(connector.name, it) },
        onAgent = { id, on -> viewModel.setAgent(connector.name, id, on) },
        onRetry = { viewModel.reconnect(connector.name).await() },
        onChoose = { tool, choice -> viewModel.choose(connector.name, tool, choice) },
        onSignIn = {
          when (val answer = viewModel.signIn(connector.name)) {
            is SignInAnswer.Open -> openSignIn(context, answer.url)
            is SignInAnswer.Connected -> true
            is SignInAnswer.Refused -> false
          }
        },
        onSignOut = { viewModel.signOut(connector.name).await() },
        onRemove = { scope.launch { viewModel.remove(connector.name).await() } },
      )
    }
    if (state.failed) Meta(stringResource(R.string.connector_change_failed), Modifier.padding(start = 8.dp), color = toneColor(Tone.Danger))
    Box(Modifier.height(24.dp))
  }
}

/** The words for a connector's state, and the outcome tone it takes: ok when connected, warning when it needs the person, danger when it fails. */
@Composable
private fun stateLine(connector: Connector): Pair<String, androidx.compose.ui.graphics.Color> {
  val grey = MaterialTheme.colorScheme.onSurfaceVariant
  return when {
    !connector.enabled -> stringResource(R.string.connector_state_off) to grey
    connector.connected -> stringResource(R.string.connector_state_connected) to toneColor(Tone.Ok)
    connector.needsSignIn -> stringResource(R.string.connector_state_sign_in) to toneColor(Tone.Warn)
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
  signingIn: Boolean,
  signInError: String?,
  onToggle: () -> Unit,
  onEnabled: (Boolean) -> Unit,
  onAgent: (String, Boolean) -> Unit,
  onRetry: suspend () -> Boolean,
  onChoose: (String, String) -> Unit,
  onSignIn: suspend () -> Boolean,
  onSignOut: suspend () -> Boolean,
  onRemove: () -> Unit,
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
    } else if (connector.enabled && (connector.failed || connector.needsSignIn)) {
      connector.error?.let { Meta(it, Modifier.padding(horizontal = 4.dp), color = toneColor(if (connector.failed) Tone.Danger else Tone.Warn)) }
    }
    // Signing in is on the card itself, open or not: it is what the connector waits for.
    if (connector.enabled && connector.needsSignIn) {
      ActionButton(
        label = stringResource(R.string.connector_sign_in),
        workingLabel = stringResource(R.string.connector_signing_in),
        doneLabel = stringResource(R.string.connector_sign_in),
        errorLabel = stringResource(R.string.connector_sign_in_failed),
        icon = "log-in",
        modifier = Modifier.testTag("connector-sign-in-${connector.name}"),
        action = onSignIn,
      )
      if (signingIn) Meta(stringResource(R.string.connector_sign_in_wait), Modifier.padding(horizontal = 4.dp))
      if (!signInError.isNullOrBlank()) Meta(signInError, Modifier.padding(horizontal = 4.dp), color = toneColor(Tone.Danger))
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
          // Grouped by what they do: the ones that read, then the ones that change something.
          val (reads, writes) = connector.tools.partition { it.effect == "read" }
          listOf(R.string.connector_tools_read to reads, R.string.connector_tools_write to writes).filter { it.second.isNotEmpty() }.forEach { (group, tools) ->
            Text(stringResource(group), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
            tools.forEach { tool -> ToolRow(connector.name, tool) { onChoose(tool.name, it) } }
          }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Meta(stringResource(R.string.connector_agents))
          FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            agents.forEach { agent -> AgentChip(agent.name, agent.id in connector.agents) { onAgent(agent.id, it) } }
          }
        }
        if (forAgent != null) MedraSwitch(connector.enabled, onEnabled, label = stringResource(R.string.connector_on), modifier = Modifier.testTag("connector-on-${connector.name}"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
          if (connector.signedIn) {
            ActionButton(
              label = stringResource(R.string.connector_sign_out),
              workingLabel = stringResource(R.string.connector_signing_out),
              doneLabel = stringResource(R.string.connector_signed_out),
              errorLabel = stringResource(R.string.connector_sign_out_failed),
              icon = "log-out",
              variant = ActionVariant.Ghost,
              action = onSignOut,
            )
          }
          if (connector.added) {
            ConfirmButton(
              label = stringResource(R.string.connector_remove),
              confirmLabel = stringResource(R.string.connector_remove_confirm),
              cancelLabel = stringResource(R.string.connector_cancel),
              modifier = Modifier.testTag("connector-remove-${connector.name}"),
              variant = ConfirmVariant.Ghost,
              rest = colors.surfaceContainer,
              onConfirm = onRemove,
            )
          }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Meta(stringResource(R.string.connector_how))
          Text(stringResource(howTo(connector.kind)), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
      }
    }
  }
}

/** One tool: its name, "new" while it asks the first time, and its Siempre, Preguntar or Nunca as three choices in a row. */
@Composable
private fun ToolRow(connector: String, tool: ConnectorTool, onChoose: (String) -> Unit) {
  Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(tool.title, style = MaterialTheme.typography.bodyMedium)
    if (tool.new) Meta(stringResource(R.string.connector_tool_new), color = toneColor(Tone.Warn))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      listOf("allow" to R.string.connector_choice_allow, "ask" to R.string.connector_choice_ask, "deny" to R.string.connector_choice_deny).forEach { (value, words) ->
        val label = stringResource(words)
        val described = stringResource(R.string.connector_choice_for, tool.title, label)
        ChoiceChip(label, tool.choice == value, Modifier.weight(1f).testTag("tool-$connector-${tool.name}-$value").semantics { contentDescription = described }) { onChoose(value) }
      }
    }
  }
}

/** One of three: chosen is the fill tone, the others sit on the surface tone, as a choice is elsewhere. */
@Composable
private fun ChoiceChip(label: String, chosen: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val fill by animateColorAsState(if (chosen) colors.primary else colors.surfaceContainer, LocalMotion.current.open(), label = "choice")
  val ink by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurfaceVariant, LocalMotion.current.open(), label = "choiceInk")
  Box(
    modifier.height(36.dp).clip(CircleShape).background(fill).selectable(chosen, role = Role.RadioButton, onClick = onClick).padding(horizontal = 8.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(label, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1)
  }
}

/**
 * The services the server's catalog offers, each opening in place with what it unlocks and its one action, and a remote
 * server by its address. A service that runs a program on the server shows the whole command, and adding it is a second
 * yes in its own button.
 */
@Composable
private fun AddPanel(
  catalog: List<CatalogEntry>,
  open: String?,
  error: String?,
  language: String,
  onOpen: (String?) -> Unit,
  onAdd: suspend (catalog: String?, url: String?, title: String?, command: String?) -> Boolean,
) {
  val colors = MaterialTheme.colorScheme
  Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(14.dp).testTag("connections-add-panel"),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    // In line with the rows below, which carry 4 dp of their own for their press tone.
    Text(stringResource(R.string.connections_add_title), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.connections_add_hint), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    catalog.forEach { entry ->
      AddRow(entry.title, if (entry.added) stringResource(R.string.connections_add_already) else entry.aboutIn(language), open == entry.id, "add-${entry.id}", dim = entry.added) { onOpen(entry.id) }
      Disclosure(open == entry.id && !entry.added) { CatalogDetail(entry, language, onAdd) }
    }
    AddRow(stringResource(R.string.connections_add_by_url), stringResource(R.string.connections_add_by_url_line), open == "url", "add-url") { onOpen("url") }
    Disclosure(open == "url") { UrlDetail(onAdd) }
    if (error != null) {
      Meta(if (error.isBlank()) stringResource(R.string.connections_add_failed) else stringResource(R.string.connections_add_refused, error), Modifier.padding(horizontal = 4.dp), color = toneColor(Tone.Danger))
    }
  }
}

@Composable
private fun AddRow(title: String, line: String, open: Boolean, tag: String, dim: Boolean = false, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).alpha(if (dim) 0.55f else 1f).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onClick).padding(horizontal = 4.dp, vertical = 6.dp).testTag(tag),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
      Text(line, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
    lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.outline) }
  }
}

@Composable
private fun CatalogDetail(entry: CatalogEntry, language: String, onAdd: suspend (String?, String?, String?, String?) -> Boolean) {
  val colors = MaterialTheme.colorScheme
  var url by rememberSaveable(entry.id) { mutableStateOf("") }
  Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (entry.ownClient) {
      Meta(stringResource(if (entry.hasClient) R.string.connections_add_own_client_set else R.string.connections_add_own_client), color = if (entry.hasClient) colors.onSurfaceVariant else toneColor(Tone.Warn))
    }
    if (entry.runsProgram) {
      // The whole command, never cut, before the person says yes to running it (the MCP security guidance asks for this).
      Text(stringResource(R.string.connections_add_runs), style = MaterialTheme.typography.bodyMedium)
      Text(
        entry.command.orEmpty(),
        Modifier.fillMaxWidth().background(colors.surfaceContainer, RoundedCornerShape(12.dp)).padding(12.dp).testTag("add-command-${entry.id}"),
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
      )
      // The yes says what it does, right under the command it runs.
      ActionButton(
        label = stringResource(R.string.connections_add_run),
        workingLabel = stringResource(R.string.connections_adding),
        doneLabel = stringResource(R.string.connections_added),
        errorLabel = stringResource(R.string.connections_add_failed),
        icon = "terminal",
        modifier = Modifier.testTag("add-run-${entry.id}"),
        action = { onAdd(entry.id, null, null, entry.command) },
      )
    } else {
      if (entry.url == null) Field(stringResource(R.string.connections_add_url), url, entry.urlHint.orEmpty(), "add-url-${entry.id}") { url = it }
      ActionButton(
        label = stringResource(R.string.connections_add_do),
        workingLabel = stringResource(R.string.connections_adding),
        doneLabel = stringResource(R.string.connections_added),
        errorLabel = stringResource(R.string.connections_add_failed),
        icon = "plus",
        enabled = entry.url != null || url.isNotBlank(),
        modifier = Modifier.testTag("add-do-${entry.id}"),
        action = { onAdd(entry.id, url.takeIf { entry.url == null }, null, null) },
      )
    }
  }
}

@Composable
private fun UrlDetail(onAdd: suspend (String?, String?, String?, String?) -> Boolean) {
  var url by rememberSaveable { mutableStateOf("") }
  var title by rememberSaveable { mutableStateOf("") }
  Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Field(stringResource(R.string.connections_add_url), url, "https://", "add-url-field", KeyboardType.Uri) { url = it }
    Field(stringResource(R.string.connections_add_name), title, "", "add-name-field") { title = it }
    ActionButton(
      label = stringResource(R.string.connections_add_do),
      workingLabel = stringResource(R.string.connections_adding),
      doneLabel = stringResource(R.string.connections_added),
      errorLabel = stringResource(R.string.connections_add_failed),
      icon = "plus",
      enabled = url.isNotBlank(),
      modifier = Modifier.testTag("add-url-do"),
      action = { onAdd(null, url, title, null) },
    )
  }
}

/** A field as a tray: a tone off its surroundings, a step lighter while it has the focus, and no line. */
@Composable
private fun Field(label: String, value: String, placeholder: String, tag: String, keyboard: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val tray by animateColorAsState(if (focused) colors.surfaceContainerHigh else colors.surfaceContainer, LocalMotion.current.press(), label = "tray")
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Meta(label)
    Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).background(tray, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp)) {
      if (value.isEmpty() && placeholder.isNotEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = colors.outline)
      BasicTextField(
        value,
        onChange,
        Modifier.fillMaxWidth().testTag(tag).semantics { contentDescription = label },
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.onSurface),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        interactionSource = source,
      )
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
