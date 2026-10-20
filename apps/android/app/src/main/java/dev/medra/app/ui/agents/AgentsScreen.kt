package dev.medra.app.ui.agents

import androidx.compose.animation.AnimatedVisibility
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
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.data.Agent
import dev.medra.app.data.AppLevel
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
fun AgentsScreen(onTalk: (String) -> Unit, modifier: Modifier = Modifier, onRoutines: (String) -> Unit = {}, onMemory: (String) -> Unit = {}, onConnections: (String) -> Unit = {}) {
  val viewModel: AgentsViewModel = viewModel { AgentsViewModel() }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val scroll = rememberScrollState()
  val settings = remember { AgentsSettings() }
  val reach by remember { Connection.shared().state }.collectAsStateWithLifecycle()
  // The list is read again while the screen is open, so the ring of an agent that starts or stops working follows.
  LaunchedEffect(Unit) {
    while (true) {
      delay(settings.pollMillis)
      viewModel.refresh()
    }
  }
  // A question asked inside a card is taken back by a touch anywhere else on the screen.
  AskHostScope(modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(stringResource(R.string.agents_and_apps), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 12.dp, top = 24.dp, bottom = 8.dp))
      if (state.agents == null) {
        // Nothing to show yet: the first load holds the shape of the cards to come, and a failed one says so.
        FirstLoad(loading = state.loading, placeholder = { AgentsSkeleton() }) {
          // Without a connection the line at the top says so, and the list comes back by itself; this is a server that failed.
          if (reach !is Reach.Unreachable) EmptyState(stringResource(R.string.agents_unreachable), Modifier.clickable { viewModel.load() }, icon = "cloud-off", description = stringResource(R.string.agents_unreachable_hint))
        }
      } else {
        if (state.yours.isNotEmpty()) Meta(stringResource(R.string.agents_yours), Modifier.padding(start = 12.dp))
        AnimatedList(
          state.yours,
          key = { it.id },
          spacing = 8.dp,
          empty = if (state.offers.isEmpty()) ({ EmptyState(stringResource(R.string.agents_empty), icon = "bot", description = stringResource(R.string.agents_empty_hint)) }) else null,
        ) { agent ->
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
            onPause = { viewModel.pause(agent.id).await() },
            onResume = { viewModel.resume(agent.id).await() },
            onLetGo = { viewModel.release(agent.id).await() },
            onTerms = { autonomy, days, changeTerm -> viewModel.terms(agent.id, autonomy, days, changeTerm) },
            apps = state.apps.map { it.app },
            onLevel = { app, level -> viewModel.setLevel(agent.id, app, level).await() },
          )
        }
        if (state.failed) Meta(stringResource(R.string.agent_action_failed), color = MaterialTheme.colorScheme.error)
        // What agents made for the person: each app opens in place out of its row.
        if (state.apps.isNotEmpty()) {
          Meta(stringResource(R.string.apps_yours), Modifier.padding(start = 12.dp, top = 16.dp))
          AppRows(state.apps)
        }
        if (state.offers.isNotEmpty()) {
          Meta(stringResource(R.string.agents_offers), Modifier.padding(start = 12.dp, top = 16.dp))
          // An offer that is hired leaves here and comes in above as one of yours.
          AnimatedList(state.offers, key = { it.id }, spacing = 8.dp) { offer ->
            OfferCard(offer, state.apps.map { it.app }, onHire = { given -> viewModel.hire(offer.id, given).await() }, onNotNow = { viewModel.dismiss(offer.id) })
          }
        }
      }
    }
  }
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
        MiniAppIcon(app.icon, 40.dp, paused = app.paused, tone = colors.surface)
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
private fun sourceName(key: String): String =
  when (key) {
    "notes" -> stringResource(R.string.source_notes)
    "weather" -> stringResource(R.string.source_weather)
    "web" -> stringResource(R.string.source_web)
    "notifications" -> stringResource(R.string.source_notifications)
    else -> key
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

/** A quiet link on an agent's card to a page of its own: the notes it used ("What it knows"), or its connections. */
@Composable
private fun CardLink(icon: String, label: String, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(12.dp)).pressTone(RoundedCornerShape(12.dp), role = Role.Button, onClick = onClick).padding(horizontal = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    lucide(icon)?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
    Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    lucide("chevron-right")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.outline) }
  }
}

/** A round icon button on a card, the size and tone of the scenario's profile actions. */
@Composable
private fun CardIcon(icon: String, description: String, onClick: () -> Unit) {
  Box(Modifier.size(36.dp).background(MaterialTheme.colorScheme.surfaceContainer, CircleShape).pressTone(CircleShape, onClick = onClick), contentAlignment = Alignment.Center) {
    lucide(icon)?.let { Icon(it, description, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}

/** What an agent is, under its name: that it is working (in violet, the colour of an agent being here), that it is paused, or its role. */
@Composable
private fun Subline(agent: Agent) {
  when {
    agent.working -> Text(stringResource(R.string.agent_working), style = MaterialTheme.typography.labelSmall, color = Violet)
    agent.paused -> Meta(listOfNotNull(agent.role.ifBlank { null }, stringResource(R.string.agent_paused_label)).joinToString(" · "))
    agent.muted -> Meta(listOfNotNull(agent.role.ifBlank { null }, stringResource(R.string.notices_muted_label)).joinToString(" · "))
    agent.role.isNotBlank() -> Meta(agent.role)
  }
}

/**
 * One of your agents as a card: its avatar, which shows what it is doing, what it is, the last thing it said, and its
 * terms. It opens inside itself: the card grows, the terms and actions arrive after it, and on closing they leave before it
 * folds back. Pausing and letting go ask in their own square, in the same card. The general agent has no terms, but opens
 * for the apps it reaches.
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
  onPause: suspend () -> Boolean,
  onResume: suspend () -> Boolean,
  onLetGo: suspend () -> Boolean,
  onTerms: (autonomy: String?, days: Int?, changeTerm: Boolean) -> Unit,
  apps: List<dev.medra.app.data.MedraApp> = emptyList(),
  onLevel: suspend (String, AppLevel) -> Boolean = { _, _ -> false },
) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val look = LocalOpenMotion.current
  val t = look.timeline(motion)
  val opens = true
  Column(
    Modifier.fillMaxWidth().animateContentSize(if (open) motion.open() else motion.close()).clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // A paused agent is shown dimmed and in words, not with a badge.
    Column(Modifier.alpha(if (agent.paused) 0.55f else 1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = if (opens) onToggle else onTalk),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          AgentAvatar(agent, LocalAvatarSettings.current.cardDp.dp)
          Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            FadingText(agent.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
            Subline(agent)
          }
        }
        if (!agent.paused) CardIcon("message-circle", stringResource(R.string.talk), onTalk)
        // What wakes it with nobody talking to it: its routines and the log of its wakes.
        CardIcon("alarm-clock", stringResource(R.string.routines_open), onRoutines)
        // Whether what it sends reaches the phone: the bell is struck through while it is muted.
        CardIcon(if (agent.muted) "bell-off" else "bell", stringResource(if (agent.muted) R.string.notices_unmute else R.string.notices_mute), onMute)
        if (opens) CardIcon("sliders", stringResource(R.string.agent_terms), onToggle)
      }
      agent.said?.let { Text("“$it”", style = MaterialTheme.typography.bodyMedium) }
      // What it knows about the person (the notes it read or wrote), and the outside services whose tools it may use.
      FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        CardLink("notebook-text", stringResource(R.string.memory_open_agent), onMemory)
        CardLink("plug", stringResource(R.string.connections), onConnections)
      }
      if (!open) Facts(termFacts(agent), agent)
    }
    // The size is the card's to animate, so the controls only fade: after the card on opening, before it on closing.
    AnimatedVisibility(open && opens, enter = fadeIn(tween(t.contentOpen, t.contentDelay, MedraEase)), exit = fadeOut(tween(t.contentLeave, easing = MedraEase))) {
      AgentControls(agent, settings, onPause, onResume, onLetGo, onTerms, apps = apps, onLevel = onLevel)
    }
  }
}

/**
 * An agent that could be hired, with its terms already set: what it reads, where it runs and what it keeps, as its tools say.
 * "Acceso a apps" folds under it, to give it apps before it is hired; it starts with none, as a hire does. Hire hires it
 * where it is with those apps; "Not now" puts it away until the screen is opened again.
 */
@Composable
private fun OfferCard(agent: Agent, apps: List<dev.medra.app.data.MedraApp>, onHire: suspend (Map<String, AppLevel>) -> Boolean, onNotNow: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  var given by remember(agent.id) { mutableStateOf(emptyMap<String, AppLevel>()) }
  Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      AgentAvatar(agent, LocalAvatarSettings.current.cardDp.dp, state = AvatarState.Idle)
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        FadingText(agent.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
        if (agent.role.isNotBlank()) Meta(agent.role)
      }
      HireButton({ onHire(apps.associate { it.id to (given[it.id] ?: AppLevel.None) }) })
      CardIcon("x", stringResource(R.string.offer_not_now), onNotNow)
    }
    agent.offer?.let { Facts(offerFacts(it)) }
    HireAccess(given, apps, onChange = { given = it })
  }
}
