package dev.medra.app.ui.agents

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.animation.AnimatedVisibility
import dev.medra.app.ui.actions.disclosureIn
import dev.medra.app.ui.actions.disclosureOut
import dev.medra.app.ui.actions.removalPlan
import dev.medra.app.settings.RemovalKind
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
import androidx.compose.runtime.key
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
import dev.medra.app.ui.components.PickerItem
import dev.medra.app.ui.components.SearchPicker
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
fun ConnectionsScreen(
  agentId: String?,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  addEntry: String? = null,
  /** The server whose card is open when the screen opens: its page, from an agent's list. */
  openEntry: String? = null,
  api: ConnectorsApi? = null,
  pickerSettings: dev.medra.app.settings.PickerSettings = dev.medra.app.settings.PickerSettings(),
) {
  val viewModel: ConnectionsViewModel = viewModel(key = "connections:$agentId:$addEntry:$openEntry") { ConnectionsViewModel(agentId, api ?: ConnectorsApi.of(), addEntry, pickerSettings, openEntry) }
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
        state,
        language = language,
        onQuery = viewModel::search,
        onPickerOpen = viewModel::setPickerOpen,
        onPick = viewModel::pick,
        onAdd = { request -> viewModel.add(request.catalog, request.url, request.title, request.command, request.registry, request.values, request.setup).await() },
      )
    }
    if (connectors == null && !state.loading) EmptyState(stringResource(R.string.connections_unreachable), icon = "cloud-off")
    if (connectors != null && connectors.isEmpty() && !state.adding) {
      EmptyState(stringResource(R.string.connections_empty), icon = "plug", description = stringResource(R.string.connections_empty_hint))
      // The services the server knows, each with what it gives the agents: a tap opens it, ready to add.
      starterServices(state.catalog).forEach { entry ->
        StarterRow(entry, language) { viewModel.setAdding(true); viewModel.pick(entry.id) }
      }
    }
    AnimatedList(connectors.orEmpty(), key = { it.name }, spacing = 8.dp) { connector ->
      ConnectorCard(
        connector,
        agents = state.agents,
        forAgent = agent,
        open = state.open == connector.name,
        signingIn = state.signingIn == connector.name,
        signInError = state.signInError?.takeIf { it.first == connector.name }?.let { it.second ?: "" },
        setupError = state.setupError?.takeIf { it.first == connector.name }?.let { it.second ?: "" },
        language = language,
        onSetup = { values, way -> viewModel.setup(connector.name, values, way).await() },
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
        pickerSettings = pickerSettings,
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
    connector.needsSetup -> stringResource(R.string.connector_state_setup) to setupTone(connector)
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
  setupError: String?,
  language: String,
  onSetup: suspend (Map<String, String?>, String?) -> Boolean,
  onToggle: () -> Unit,
  onEnabled: (Boolean) -> Unit,
  onAgent: (String, Boolean) -> Unit,
  onRetry: suspend () -> Boolean,
  onChoose: (String, String) -> Unit,
  onSignIn: suspend () -> Boolean,
  onSignOut: suspend () -> Boolean,
  onRemove: () -> Unit,
  pickerSettings: dev.medra.app.settings.PickerSettings,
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
    // Why it does not connect, once: a secret the server lacks, or the reason in the person's words with what to do, or,
    // when there are none for it, as the server said it.
    val because = reasonLine(connector.reason)
    if (connector.enabled && connector.missing.isNotEmpty()) {
      Meta(stringResource(R.string.connector_missing, connector.missing.joinToString(", ")), Modifier.padding(horizontal = 4.dp), color = toneColor(Tone.Danger))
    } else if (connector.enabled && because != null && (connector.failed || connector.needsSetup)) {
      Meta(stringResource(because), Modifier.padding(horizontal = 4.dp).testTag("connector-reason-${connector.name}"), color = if (connector.failed) toneColor(Tone.Danger) else setupTone(connector))
    } else if (connector.enabled && (connector.failed || connector.needsSignIn || connector.needsSetup)) {
      connector.error?.let { Meta(it, Modifier.padding(horizontal = 4.dp), color = toneColor(if (connector.failed) Tone.Danger else Tone.Warn)) }
    }
    // Setting it up is on the card itself while it needs it, as signing in is; open, it is there to change what was given.
    if (connector.enabled && (connector.needsSetup || (open && connector.setup.fields.isNotEmpty()))) {
      SetupPanel(connector, language, setupError, onSetup)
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
        AgentChooser(stringResource(R.string.connector_agents), agents, connector.agents, onAgent, "connector-agents-${connector.name}", pickerSettings)
        if (forAgent != null) MedraSwitch(connector.enabled, onEnabled, label = stringResource(R.string.connector_on), modifier = Modifier.testTag("connector-on-${connector.name}"))
        var removing by remember { mutableStateOf(false) }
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
              onAsking = { removing = it },
              onConfirm = onRemove,
            )
          }
        }
        // Removing a connection still asks, and says what goes with it (ui/actions/Removals.kt).
        AnimatedVisibility(removing, enter = disclosureIn(), exit = disclosureOut()) {
          val plan = removalPlan(RemovalKind.Connection)
          Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(plan.words, connector.title), style = MaterialTheme.typography.bodyMedium)
            plan.detail?.let { Meta(stringResource(it)) }
          }
        }
        // The guide is in the setup above when it asks for something; otherwise it is here, or the short words for its kind.
        if (connector.setup.fields.isEmpty()) {
          val guide = connector.setup.guide
          if (guide != null) {
            GuideView(guide, language, open = false, tag = "guide-${connector.name}")
          } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Meta(stringResource(R.string.connector_how))
              Text(stringResource(howTo(connector.kind)), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
          }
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
 * What an empty screen offers: the services of the server's own catalog not added yet, in its order. The MCP registry's
 * are left to the search, since they come without a guide.
 */
internal fun starterServices(catalog: List<CatalogEntry>): List<CatalogEntry> = catalog.filter { it.source != "registry" && !it.added }

/** One service on the empty screen: its name, what it gives the agents and what setting it up takes. */
@Composable
private fun StarterRow(entry: CatalogEntry, language: String, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).pressTone(RoundedCornerShape(22.dp), role = Role.Button, onClick = onClick)
      .padding(horizontal = 16.dp, vertical = 14.dp).testTag("starter-${entry.id}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(entry.title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
      entry.aboutIn(language).takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
      Meta(stringResource(setupLine(entry.setup)))
    }
    lucide("chevron-right")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.outline) }
  }
}

/** What adding a connector sends: which entry (of the catalog or the MCP registry) or address, and the values that set it up. */
data class AddRequest(
  val catalog: String? = null,
  val registry: String? = null,
  val url: String? = null,
  val title: String? = null,
  val command: String? = null,
  val values: Map<String, String> = emptyMap(),
  val setup: String? = null,
)

/**
 * The panel to add a connector: a picker with a search over the server's catalog (its own services first, with their
 * guides, then the MCP registry's), and a last row to add one by its address. The service picked opens below the picker
 * with what it unlocks, what it needs, its guide and the fields it asks for, and one action that adds it with them. A
 * service that runs a program on the server shows the whole command, and adding it is a second yes in its own button.
 */
@Composable
private fun AddPanel(
  state: ConnectionsState,
  language: String,
  onQuery: (String) -> Unit,
  onPickerOpen: (Boolean) -> Unit,
  onPick: (String?) -> Unit,
  onAdd: suspend (AddRequest) -> Boolean,
) {
  val colors = MaterialTheme.colorScheme
  val registryLine = stringResource(R.string.connections_add_from_registry)
  val addedLine = stringResource(R.string.connections_add_already)
  val byUrl = stringResource(R.string.connections_add_by_url)
  Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(14.dp).testTag("connections-add-panel"),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // In line with the rows below, which carry 4 dp of their own for their press tone.
    Text(stringResource(R.string.connections_add_title), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.connections_add_hint), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    val items =
      state.catalog.map { entry ->
        val about = entry.aboutIn(language)
        val line = if (entry.added) addedLine else if (entry.source == "registry") listOf(registryLine, about).filter { it.isNotBlank() }.joinToString(" · ") else about
        PickerItem(entry.id, entry.title, line.ifBlank { null }, dim = entry.added)
      }
    val picked = state.picked?.takeIf { it.id == state.addOpen }
    SearchPicker(
      label = stringResource(R.string.connections_add_service),
      items = items,
      chosen = state.addOpen,
      chosenTitle = if (state.addOpen == "url") byUrl else picked?.title,
      query = state.catalogQuery,
      onQuery = onQuery,
      open = state.pickerOpen,
      onOpen = onPickerOpen,
      onPick = onPick,
      placeholder = stringResource(R.string.connections_add_choose),
      searchLabel = stringResource(R.string.connections_add_search),
      tag = "add-catalog",
      loading = state.catalogLoading,
      footer = {
        AddRow(byUrl, stringResource(R.string.connections_add_by_url_line), state.addOpen == "url", "add-url") { onPick("url") }
      },
    )
    if (picked != null) {
      key(picked.id) { CatalogDetail(picked, language, onAdd) }
    }
    if (state.addOpen == "url") UrlDetail(onAdd)
    val error = state.addError
    if (error != null) {
      Meta(if (error.isBlank()) stringResource(R.string.connections_add_failed) else stringResource(R.string.connections_add_refused, error), Modifier.padding(horizontal = 4.dp), color = toneColor(Tone.Danger))
    }
  }
}

@Composable
private fun AddRow(title: String, line: String, open: Boolean, tag: String, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(12.dp)).pressTone(RoundedCornerShape(12.dp), role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp).testTag(tag),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    lucide("link")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(title, style = MaterialTheme.typography.bodyLarge)
      Text(line, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
    if (open) lucide("check")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurface) }
  }
}

@Composable
private fun CatalogDetail(entry: CatalogEntry, language: String, onAdd: suspend (AddRequest) -> Boolean) {
  val colors = MaterialTheme.colorScheme
  var url by rememberSaveable(entry.id) { mutableStateOf("") }
  var way by rememberSaveable(entry.id) { mutableStateOf(entry.setup) }
  var values by remember(entry.id) { mutableStateOf(mapOf<String, String>()) }
  // The fields of another way are not known here; picking one adds it that way, and its card asks for the rest.
  val fields = if (way == entry.setup) entry.fields else emptyList()
  Column(Modifier.padding(horizontal = 4.dp).testTag("add-detail-${entry.id}"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    entry.aboutIn(language).takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    if (entry.added) Meta(stringResource(R.string.connections_add_already_line))
    Meta(stringResource(setupLine(way)), Modifier.testTag("add-needs-${entry.id}"), color = if (way in setOf("none", "sign_in", "unknown")) colors.onSurfaceVariant else toneColor(Tone.Warn))
    SetupWays(way, entry.alternatives.filter { it != way } + listOf(entry.setup).filter { it != way }, "add-way-${entry.id}") { way = it }
    if (entry.runsProgram) {
      // The whole command, never cut, before the person says yes to running it (the MCP security guidance asks for this).
      Text(stringResource(R.string.connections_add_runs), style = MaterialTheme.typography.bodyMedium)
      Text(
        entry.command.orEmpty(),
        Modifier.fillMaxWidth().background(colors.surfaceContainer, RoundedCornerShape(12.dp)).padding(12.dp).testTag("add-command-${entry.id}"),
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
      )
    }
    if (way == entry.setup) entry.guide?.let { GuideView(it, language, open = fields.isNotEmpty(), tag = "add-guide-${entry.id}") }
    if (!entry.runsProgram && entry.url == null) Field(stringResource(R.string.connections_add_url), url, entry.urlHint.orEmpty(), "add-url-${entry.id}", KeyboardType.Uri) { url = it }
    if (fields.isNotEmpty()) {
      SetupFields(fields, values, language, "add-field-${entry.id}") { name, value -> values = values + (name to value) }
      Meta(stringResource(R.string.setup_secret_note))
    }
    val ready = (entry.runsProgram || entry.url != null || url.isNotBlank()) && fields.all { !it.required || it.default != null || !values[it.name].isNullOrBlank() }
    ActionButton(
      label = stringResource(if (entry.runsProgram) R.string.connections_add_run else if (fields.isNotEmpty()) R.string.setup_save else R.string.connections_add_do),
      workingLabel = stringResource(if (fields.isNotEmpty()) R.string.setup_saving else R.string.connections_adding),
      doneLabel = stringResource(R.string.connections_added),
      errorLabel = stringResource(R.string.connections_add_failed),
      icon = if (entry.runsProgram) "terminal" else "plus",
      enabled = ready,
      modifier = Modifier.testTag(if (entry.runsProgram) "add-run-${entry.id}" else "add-do-${entry.id}"),
      action = {
        val fromRegistry = entry.source == "registry"
        onAdd(
          AddRequest(
            catalog = entry.id.takeUnless { fromRegistry },
            registry = entry.id.takeIf { fromRegistry },
            url = url.takeIf { !entry.runsProgram && entry.url == null },
            command = entry.command.takeIf { entry.runsProgram },
            values = values.filterValues { it.isNotBlank() },
            setup = way.takeIf { it != entry.setup },
          )
        )
      },
    )
  }
}

@Composable
private fun UrlDetail(onAdd: suspend (AddRequest) -> Boolean) {
  var url by rememberSaveable { mutableStateOf("") }
  var title by rememberSaveable { mutableStateOf("") }
  Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Field(stringResource(R.string.connections_add_url), url, "https://", "add-url-field", KeyboardType.Uri) { url = it }
    Field(stringResource(R.string.connections_add_name), title, "", "add-name-field") { title = it }
    Meta(stringResource(R.string.connections_add_url_checks))
    ActionButton(
      label = stringResource(R.string.connections_add_do),
      workingLabel = stringResource(R.string.connections_adding),
      doneLabel = stringResource(R.string.connections_added),
      errorLabel = stringResource(R.string.connections_add_failed),
      icon = "plus",
      enabled = url.isNotBlank(),
      modifier = Modifier.testTag("add-url-do"),
      action = { onAdd(AddRequest(url = url, title = title)) },
    )
  }
}

/**
 * Setting a connector up on its card: what it needs and why it is not there yet, its guide (open while it needs setting
 * up), the fields it asks for, the other ways it can be set up, and one action that sends what was typed. What the
 * server answers is the card's new state: connected, a sign-in, or the reason it is still not.
 */
@Composable
private fun SetupPanel(connector: Connector, language: String, error: String?, onSetup: suspend (Map<String, String?>, String?) -> Boolean) {
  val setup = connector.setup
  var values by remember(connector.name, setup.kind) { mutableStateOf(mapOf<String, String>()) }
  val scope = rememberCoroutineScope()
  Column(Modifier.padding(horizontal = 4.dp).testTag("setup-${connector.name}"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Meta(stringResource(setupLine(setup.kind)))
    SetupWays(setup.kind, setup.alternatives, "setup-way-${connector.name}") { way ->
      // Another way is kept at once, and then asks for its own fields.
      values = emptyMap()
      scope.launch { onSetup(emptyMap(), way) }
    }
    setup.guide?.let { GuideView(it, language, open = connector.needsSetup, tag = "setup-guide-${connector.name}") }
    if (setup.fields.isNotEmpty()) {
      SetupFields(setup.fields, values, language, "setup-field-${connector.name}") { name, value -> values = values + (name to value) }
      Meta(stringResource(R.string.setup_secret_note))
      ActionButton(
        // A value the service refused is replaced in place, by what is typed over it.
        label = stringResource(if (setup.fields.any { it.refused }) R.string.setup_replace else R.string.setup_save),
        workingLabel = stringResource(R.string.setup_saving),
        doneLabel = stringResource(R.string.setup_saved),
        errorLabel = stringResource(R.string.setup_save_failed),
        icon = "check",
        enabled = readyToSend(setup.fields, values),
        modifier = Modifier.testTag("setup-save-${connector.name}"),
        action = {
          val ok = onSetup(values.filterValues { it.isNotBlank() }, null)
          if (ok) values = emptyMap()
          ok
        },
      )
    }
    if (!error.isNullOrBlank()) Meta(stringResource(R.string.setup_refused, error), color = toneColor(Tone.Danger))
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
