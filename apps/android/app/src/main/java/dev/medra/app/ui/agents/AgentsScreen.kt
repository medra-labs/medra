package dev.medra.app.ui.agents

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import dev.medra.app.settings.RemovalKind
import dev.medra.app.ui.actions.Removals
import dev.medra.app.ui.actions.removalPlan
import dev.medra.app.ui.motion.MenuItem
import dev.medra.app.ui.motion.PopoverMenu
import kotlinx.coroutines.launch
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import androidx.compose.runtime.saveable.rememberSaveable
import dev.medra.app.settings.LocalListSettings
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.components.FullListHeader
import dev.medra.app.ui.components.SeeAllRow
import dev.medra.app.ui.components.capped
import dev.medra.app.ui.settings.matchesQuery
import dev.medra.app.data.Agent
import dev.medra.app.data.AppLevel
import dev.medra.app.data.Given
import dev.medra.app.data.UseKind
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.medra.app.data.Connection
import dev.medra.app.data.Reach
import dev.medra.app.theme.Violet
import dev.medra.app.settings.AvatarState
import dev.medra.app.ui.actions.AskHostScope
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.AnimatedList
import dev.medra.app.ui.feedback.FirstLoad
import dev.medra.app.ui.feedback.Skeleton
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.LocalOpenMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.close
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.timeline
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.apps.AppRow
import dev.medra.app.ui.apps.LocalAppsSettings
import dev.medra.app.ui.apps.LocalOpenApp
import dev.medra.app.ui.apps.MiniAppIcon
import dev.medra.app.ui.apps.appOriginKey
import dev.medra.app.ui.apps.rowSubline
import dev.medra.app.ui.motion.opensFrom
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.EmptyState

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

/** What is running for you, then what could be. A card opens in place with its terms and what can be done to it. */
@Composable
fun AgentsScreen(
  onTalk: (String) -> Unit,
  modifier: Modifier = Modifier,
  onRoutines: (String) -> Unit = {},
  onMemory: (String) -> Unit = {},
  onConnections: (String) -> Unit = {},
  /** Opens a skill in its editor. */
  onSkill: (String) -> Unit = {},
  /** Opens one MCP server's page from an agent's card, its card open there. */
  onConnection: (agent: String, name: String) -> Unit = { _, _ -> },
) {
  val viewModel: AgentsViewModel = viewModel { AgentsViewModel() }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val scroll = rememberScrollState()
  val settings = remember { AgentsSettings() }
  val reach by remember { Connection.shared().state }.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  // The list is read again while the screen is in front, so the ring of an agent that starts or stops working follows: often
  // while one works, seldom while all rest, and not at all with Medra in the background or the screen off.
  val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(lifecycle) {
    lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
      while (true) {
        delay(agentsPollMillis(viewModel.state.value.agents, settings))
        viewModel.refresh()
      }
    }
  }
  // A question asked inside a card is taken back by a touch anywhere else on the screen.
  AskHostScope(modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      val lists = LocalListSettings.current
      // "Ver todo" opens one whole list in place of the screen, with a search when it is long; back returns.
      var seeAll by rememberSaveable { mutableStateOf<String?>(null) }
      var query by rememberSaveable(seeAll) { mutableStateOf("") }
      val agentCard: @Composable (Agent) -> Unit = { agent ->
        AgentCard(
          agent,
          settings,
          open = state.open == agent.id,
          onToggle = { viewModel.toggle(agent.id) },
          onTalk = { onTalk(agent.id) },
          onRoutines = { onRoutines(agent.id) },
          onMemory = { onMemory(agent.id) },
          onConnections = { onConnections(agent.id) },
          onMute = { viewModel.mute(agent.id, !agent.muted) },
          // A pause takes effect now and offers Undo; letting go leaves the list now and is made once its Undo is over
          // (ui/actions/Removals.kt), so neither asks a second time.
          onPause = {
            scope.launch {
              if (viewModel.setPaused(agent.id, true)) {
                val plan = removalPlan(RemovalKind.AgentPaused)
                Removals.shared.made(RemovalKind.AgentPaused, context.getString(plan.words, agent.name), plan.detail?.let(context::getString)) { viewModel.setPaused(agent.id, false) }
              }
            }
          },
          onResume = { scope.launch { viewModel.setPaused(agent.id, false) } },
          onLetGo = {
            val plan = removalPlan(RemovalKind.Agent)
            Removals.shared.remove(
              RemovalKind.Agent,
              context.getString(plan.words, agent.name),
              plan.detail?.let(context::getString),
              hide = { viewModel.hide(agent.id, true) },
              restore = { viewModel.hide(agent.id, false) },
              commit = { viewModel.releaseForGood(agent.id) },
            )
          },
          onTerms = { autonomy, days, changeTerm -> viewModel.terms(agent.id, autonomy, days, changeTerm) },
          uses = state.uses,
          onUse = { kind, key, level -> viewModel.setUse(agent.id, kind, key, level).await() },
          onOpenUse = { kind, key -> if (kind == UseKind.Skills) onSkill(key) else if (kind == UseKind.Connections) onConnection(agent.id, key) },
          tools = state.tools[agent.id],
          onTool = { tool, permission -> viewModel.setTool(agent.id, tool, permission).await() },
        )
      }
      when {
        seeAll == SEE_AGENTS && state.agents != null -> {
          FullListHeader(stringResource(R.string.block_agents), query, { query = it }, state.yours.size >= lists.searchFrom, onBack = { seeAll = null }, modifier = Modifier.padding(top = 16.dp))
          AnimatedList(state.yours.filter { matchesQuery(query, it.name, it.role) }, key = { it.id }, spacing = 8.dp) { agentCard(it) }
        }
        seeAll == SEE_APPS -> {
          FullListHeader(stringResource(R.string.apps_yours), query, { query = it }, state.apps.size >= lists.searchFrom, onBack = { seeAll = null }, modifier = Modifier.padding(top = 16.dp))
          AppRows(state.apps.filter { matchesQuery(query, it.app.name) })
        }
        else -> {
          Text(stringResource(R.string.agents_and_apps), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 12.dp, top = 24.dp, bottom = 8.dp))
          if (state.agents == null) {
            // Nothing to show yet: the first load holds the shape of the cards to come, and a failed one says so.
            FirstLoad(loading = state.loading, placeholder = { AgentsSkeleton() }) {
              // Without a connection the line at the top says so, and the list comes back by itself; this is a server that failed.
              if (reach !is Reach.Unreachable) EmptyState(stringResource(R.string.agents_unreachable), Modifier.clickable { viewModel.load() }, icon = "cloud-off", description = stringResource(R.string.agents_unreachable_hint))
            }
          } else {
            val agents = capped(state.yours, lists.shown)
            if (state.yours.isNotEmpty()) Meta(stringResource(R.string.block_agents), Modifier.padding(start = 12.dp))
            AnimatedList(
              agents.shown,
              key = { it.id },
              spacing = 8.dp,
              empty = if (state.offers.isEmpty()) ({ EmptyState(stringResource(R.string.agents_empty), icon = "bot", description = stringResource(R.string.agents_empty_hint)) }) else null,
            ) { agentCard(it) }
            if (agents.more > 0) SeeAllRow(state.yours.size, { seeAll = SEE_AGENTS }, tag = "see-all-agents")
            if (state.failed) Meta(stringResource(R.string.agent_action_failed), color = MaterialTheme.colorScheme.error)
            // What agents made for the person: each app opens in place out of its row.
            if (state.apps.isNotEmpty()) {
              val apps = capped(state.apps, lists.shown)
              Meta(stringResource(R.string.apps_yours), Modifier.padding(start = 12.dp, top = 16.dp))
              AppRows(apps.shown)
              if (apps.more > 0) SeeAllRow(state.apps.size, { seeAll = SEE_APPS }, tag = "see-all-apps")
            }
            if (state.offers.isNotEmpty()) {
              // One offer at a time: an offer that is hired leaves here and comes in above as one of yours.
              OfferPager(state.offers) { offer ->
                OfferCard(offer, state.uses[UseKind.Apps].orEmpty(), onHire = { given, others -> viewModel.hire(offer.id, given, others).await() }, onNotNow = { viewModel.dismiss(offer.id) })
              }
            }
          }
        }
      }
    }
  }
}

private const val SEE_AGENTS = "agents"
private const val SEE_APPS = "apps"

/**
 * The offers one at a time, under their heading: the one in view, and beside the heading where it is among them ("2 de 5")
 * with the previous and the next as icons. When the one in view leaves (hired or put away), the next takes its place.
 */
@Composable
private fun OfferPager(offers: List<Agent>, card: @Composable (Agent) -> Unit) {
  var at by rememberSaveable { mutableStateOf(0) }
  val index = at.coerceIn(0, offers.lastIndex)
  Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
    Meta(stringResource(R.string.agents_offers), Modifier.weight(1f))
    if (offers.size > 1) {
      Meta(stringResource(R.string.offers_position, index + 1, offers.size), Modifier.testTag("offers-position"))
      MedraButton({ at = (index - 1).coerceAtLeast(0) }, icon = "chevron-left", description = stringResource(R.string.offers_previous), variant = ButtonVariant.Ghost, size = ButtonSize.Icon, enabled = index > 0, modifier = Modifier.testTag("offers-previous"))
      MedraButton({ at = (index + 1).coerceAtMost(offers.lastIndex) }, icon = "chevron-right", description = stringResource(R.string.offers_next), variant = ButtonVariant.Ghost, size = ButtonSize.Icon, enabled = index < offers.lastIndex, modifier = Modifier.testTag("offers-next"))
    }
  }
  val offer = offers[index]
  androidx.compose.runtime.key(offer.id) { card(offer) }
}

/**
 * The person's apps in one card, a row each (the library scenario's "Made for you"): the template's icon, the name, the
 * template and the line of figures, and "paused" when it is. A row opens its app in its own task, growing out of the row.
 */
@Composable
private fun AppRows(rows: List<AppRow>) {
  val colors = MaterialTheme.colorScheme
  val open = LocalOpenApp.current
  val look = LocalAppsSettings.current
  Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(6.dp)) {
    AnimatedList(rows, key = { it.app.id }, spacing = 0.dp) { row ->
      val app = row.app
      Row(
        Modifier.fillMaxWidth().opensFrom(appOriginKey(app.id), 16.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp)) { open(app.id) }.padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        MiniAppIcon(app.icon, 40.dp, paused = app.paused, tone = colors.surface, hue = app.hue)
        Column(Modifier.weight(1f).alpha(if (app.paused) look.pausedAlpha else 1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
          FadingText(app.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
          // A live app says its figure and when it is from; a note app its template and its figures (rowSubline).
          rowSubline(row)?.let { Meta(it) }
        }
        if (app.paused) Meta(stringResource(R.string.app_paused_label))
      }
    }
  }
}

/** The shape of the cards that will come: a round face and two lines, as an agent card has them. */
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

/** The end of the term as plain text, such as "6 Nov". */
internal fun day(ends: String?): String? =
  ends?.let { runCatching { LocalDate.parse(it).format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())) }.getOrNull() }

/** The words for one fact of a card. A source with no words of ours is said as the backend named it. */
@Composable
internal fun factText(fact: Fact, agent: Agent? = null): String =
  when (fact.kind) {
    FactKind.Reads -> stringResource(R.string.offer_reads, sourceName(fact.key))
    FactKind.Writes -> stringResource(R.string.offer_writes, sourceName(fact.key))
    FactKind.Runs -> if (fact.key == "phone") stringResource(R.string.offer_runs_phone) else stringResource(R.string.offer_runs_backend)
    FactKind.Keeps -> if (fact.key == "reaches_out") stringResource(R.string.offer_reaches_out) else stringResource(R.string.offer_stays)
    FactKind.Term -> day(agent?.ends)?.let { stringResource(R.string.agent_term_until, it) } ?: stringResource(R.string.agent_term_open)
    FactKind.Autonomy ->
      when (fact.key) {
        "ask" -> stringResource(R.string.agent_fact_ask)
        "act" -> stringResource(R.string.agent_fact_act)
        else -> stringResource(R.string.agent_fact_custom)
      }
  }

@Composable
private fun sourceName(key: String): String = sourceRes(key)?.let { stringResource(it) } ?: key

/** The words for each source the server names in an agent's facts (`tool_sources` in services' settings), or null. */
fun sourceRes(key: String): Int? =
  when (key) {
    "notes" -> R.string.source_notes
    "weather" -> R.string.source_weather
    "web" -> R.string.source_web
    "notifications" -> R.string.source_notifications
    "learning" -> R.string.source_learning
    "net" -> R.string.source_net
    "routines" -> R.string.source_routines
    "apps" -> R.string.source_apps
    "phone" -> R.string.source_phone
    "screen" -> R.string.source_screen
    "alarms", "alarm" -> R.string.source_alarms
    else -> null
  }

/** Small facts in a row that wraps: an icon and a few words each. */
@Composable
private fun Facts(facts: List<Fact>, agent: Agent? = null) {
  if (facts.isEmpty()) return
  val colors = MaterialTheme.colorScheme
  FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    facts.forEach { f ->
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        lucide(f.icon)?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant) }
        Meta(factText(f, agent))
      }
    }
  }
}

/**
 * What the agent is doing, as one icon beside its name and never as a sentence (docs/DECISIONS.md, "Agent cards"): working,
 * waiting for the person, failed, paused or resting ([agentStatus], with its icon from [AgentsSettings.statusIcons]). Working
 * is violet, the colour of an agent being here, and turns slowly; failed takes the danger colour. TalkBack reads the state's
 * name. A muted agent also shows the struck bell.
 */
@Composable
internal fun AgentStatusIcons(agent: Agent, settings: AgentsSettings, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val status = agentStatus(agent)
  val motion = LocalMotion.current
  Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    if (agent.muted) lucide("bell-off")?.let { Icon(it, stringResource(R.string.notices_muted_label), Modifier.size(16.dp).testTag("agent-muted-${agent.id}"), tint = colors.outline) }
    val name = settings.statusIcons[status] ?: return@Row
    val tint = when (status) {
      AgentStatus.Working, AgentStatus.Waiting -> Violet
      AgentStatus.Failed -> colors.error
      else -> colors.onSurfaceVariant
    }
    val turning = status == AgentStatus.Working && settings.statusSpins && !motion.reduced
    val angle = if (turning) {
      val spin = rememberInfiniteTransition(label = "status")
      spin.animateFloat(0f, 360f, infiniteRepeatable(tween(settings.statusSpinMillis, easing = LinearEasing)), label = "statusAngle").value
    } else 0f
    lucide(name)?.let {
      Icon(it, statusName(status), Modifier.size(20.dp).graphicsLayer { rotationZ = angle }.testTag("agent-status-${agent.id}-${status.name.lowercase()}"), tint = tint)
    }
  }
}

/** The name of a state, for TalkBack and nothing else: the card shows the state as its icon. */
@Composable
internal fun statusName(status: AgentStatus): String =
  stringResource(
    when (status) {
      AgentStatus.Working -> R.string.agent_status_working
      AgentStatus.Waiting -> R.string.agent_status_waiting
      AgentStatus.Failed -> R.string.agent_status_failed
      AgentStatus.Paused -> R.string.agent_status_paused
      AgentStatus.Idle -> R.string.agent_status_idle
    },
  )

/**
 * What can be done with an agent from its card, gathered under the gear, in the order a person reaches for them: talk,
 * its routines, its notices, what it knows, its connections, its terms, and pausing or letting it go. The agent that is
 * always there cannot be paused or let go.
 */
@Composable
internal fun agentMenu(
  agent: Agent,
  open: Boolean,
  onTalk: () -> Unit,
  onRoutines: () -> Unit,
  onMute: () -> Unit,
  onMemory: () -> Unit,
  onConnections: () -> Unit,
  onToggle: () -> Unit,
  onPause: () -> Unit,
  onResume: () -> Unit,
  onLetGo: () -> Unit,
): List<MenuItem> = listOfNotNull(
  if (!agent.paused) MenuItem(stringResource(R.string.talk), "message-circle", onSelect = onTalk) else null,
  MenuItem(stringResource(R.string.routines_open), "alarm-clock", onSelect = onRoutines),
  MenuItem(stringResource(if (agent.muted) R.string.notices_unmute else R.string.notices_mute), if (agent.muted) "bell" else "bell-off", onSelect = onMute),
  MenuItem(stringResource(R.string.memory_open_agent), "notebook-text", onSelect = onMemory),
  MenuItem(stringResource(R.string.connections), "plug", onSelect = onConnections),
  MenuItem(stringResource(if (open) R.string.agent_terms_close else R.string.agent_terms), "sliders", onSelect = onToggle),
  if (!agent.core) (if (agent.paused) MenuItem(stringResource(R.string.resume), "play", onSelect = onResume) else MenuItem(stringResource(R.string.pause), "pause", onSelect = onPause)) else null,
  if (!agent.core) MenuItem(stringResource(R.string.let_go), "user-minus", onSelect = onLetGo) else null,
)

/**
 * One of your agents as a card: its avatar, which shows what it is doing, its name and role, its state as an icon, the last
 * thing it said, and its terms. Everything that can be done with it is under the gear. The card opens inside itself for its
 * terms and the apps it reaches: the card grows, they arrive after it, and on closing they leave before it folds back.
 */
@Composable
private fun AgentCard(
  agent: Agent,
  settings: AgentsSettings,
  open: Boolean,
  onToggle: () -> Unit,
  onTalk: () -> Unit,
  onRoutines: () -> Unit,
  onMemory: () -> Unit,
  onConnections: () -> Unit,
  onMute: () -> Unit,
  onPause: () -> Unit,
  onResume: () -> Unit,
  onLetGo: () -> Unit,
  onTerms: (autonomy: String?, days: Int?, changeTerm: Boolean) -> Unit,
  uses: Map<UseKind, List<UseItem>> = emptyMap(),
  onUse: suspend (UseKind, String?, String?) -> Boolean = { _, _, _ -> false },
  onOpenUse: (UseKind, String) -> Unit = { _, _ -> },
  tools: List<dev.medra.app.data.AgentTool>? = null,
  onTool: suspend (String, String?) -> Boolean = { _, _ -> false },
) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val look = LocalOpenMotion.current
  val t = look.timeline(motion)
  Column(
    Modifier.fillMaxWidth().animateContentSize(if (open) motion.open() else motion.close()).clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // A paused agent is dimmed, and its icon says it is paused.
    Column(Modifier.alpha(if (agent.paused) 0.55f else 1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onToggle),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          AgentAvatar(agent, LocalAvatarSettings.current.cardDp.dp)
          Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            FadingText(agent.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
            if (agent.role.isNotBlank()) Meta(agent.role)
          }
        }
        AgentStatusIcons(agent, settings)
        PopoverMenu(
          label = stringResource(R.string.agent_menu, agent.name),
          items = agentMenu(agent, open, onTalk, onRoutines, onMute, onMemory, onConnections, onToggle, onPause, onResume, onLetGo),
          modifier = Modifier.testTag("agent-menu-${agent.id}"),
        ) { lucide("settings")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) } }
      }
      // What it last said waits in the open card; closed, the card is its name and its role.
      if (open) agent.said?.let { Text("“$it”", style = MaterialTheme.typography.bodyMedium) }
    }
    // The size is the card's to animate, so the controls only fade: after the card on opening, before it on closing.
    AnimatedVisibility(open, enter = fadeIn(tween(t.contentOpen, t.contentDelay, MedraEase)), exit = fadeOut(tween(t.contentLeave, easing = MedraEase))) {
      AgentControls(agent, settings, onTerms, uses = uses, onUse = onUse, onOpenUse = onOpenUse, tools = tools, onTool = onTool)
    }
  }
}

/**
 * An agent that could be hired, with its terms already set: what it reads, where it runs and what it keeps, as its tools say.
 * "Acceso a apps" folds under it ([UseList], as on an agent's card), to give it apps before it is hired; every other app
 * starts at [AgentsSettings.hireOthers], what a hire has until the person gives it an app. Hire hires it where it is with
 * those apps; "Not now" puts it away until the screen is opened again.
 */
@Composable
private fun OfferCard(agent: Agent, apps: List<UseItem>, onHire: suspend (Map<String, AppLevel>, AppLevel?) -> Boolean, onNotNow: () -> Unit, settings: AgentsSettings = AgentsSettings()) {
  val colors = MaterialTheme.colorScheme
  var given by remember(agent.id) { mutableStateOf(Given(emptyMap(), settings.hireOthers)) }
  Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      AgentAvatar(agent, LocalAvatarSettings.current.cardDp.dp, state = AvatarState.Idle)
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        FadingText(agent.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
        if (agent.role.isNotBlank()) Meta(agent.role)
      }
      // Every other app is sent only when the person changed it, so the server's default for a hire holds otherwise.
      HireButton({ onHire(given.levels.mapNotNull { (k, v) -> AppLevel.of(v)?.let { k to it } }.toMap(), AppLevel.of(given.others).takeIf { given.others != settings.hireOthers }) })
      MedraButton(onNotNow, icon = "x", description = stringResource(R.string.offer_not_now), variant = ButtonVariant.Ghost, size = ButtonSize.Icon, modifier = Modifier.testTag("offer-not-now-${agent.id}"))
    }
    agent.offer?.let { Facts(offerFacts(it)) }
    if (apps.isNotEmpty()) {
      UseList(UseKind.Apps, given, apps, onSet = { key, level ->
        given = if (key == null) given.copy(others = level ?: given.others) else given.copy(levels = if (level == null) given.levels - key else given.levels + (key to level))
        true
      })
    }
  }
}
