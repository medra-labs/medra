package dev.medra.app.ui.apps

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.data.Connection
import dev.medra.app.data.MedraApp
import dev.medra.app.data.Reach
import dev.medra.app.data.RefreshOutcome
import dev.medra.app.ui.actions.ActionButtonFace
import dev.medra.app.ui.actions.ActionLabels
import dev.medra.app.ui.actions.ActionPhase
import dev.medra.app.ui.actions.ActionSize
import dev.medra.app.ui.actions.ActionVariant
import dev.medra.app.ui.actions.pressable
import dev.medra.app.ui.actions.ConfirmButton
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.Removals
import dev.medra.app.ui.actions.removalPlan
import dev.medra.app.settings.RemovalKind
import dev.medra.app.ui.actions.ConfirmVariant
import dev.medra.app.ui.actions.StatusText
import dev.medra.app.ui.actions.actionSettings
import dev.medra.app.ui.actions.disclosureIn
import dev.medra.app.ui.actions.disclosureOut
import dev.medra.app.ui.chat.ScreenIn
import dev.medra.app.ui.components.FadingLines
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.Skeleton
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MenuItem
import dev.medra.app.ui.motion.PopoverMenu
import dev.medra.app.ui.motion.Stagger
import dev.medra.app.ui.motion.StickyHeader
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.ProvideLive
import dev.medra.app.ui.render.ProvideTap
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.EmptyState
import dev.medra.app.ui.render.sandbox.LocalHoistsBackground
import dev.medra.app.ui.render.sandbox.LocalSandboxBack
import dev.medra.app.ui.render.sandbox.LocalSandboxHost
import dev.medra.app.ui.render.sandbox.NoAppHost
import dev.medra.app.ui.render.sandbox.SandboxBackdrop
import dev.medra.app.ui.render.sandbox.SandboxHost
import dev.medra.app.ui.render.sandbox.backgroundOf
import dev.medra.app.ui.render.sandbox.PieceSandbox
import dev.medra.app.ui.render.sandbox.wholeScreenPart
import dev.medra.app.ui.render.sandbox.grantsOf
import dev.medra.app.data.MedraAppDetail
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.imePadding
import kotlinx.coroutines.delay
import androidx.compose.runtime.DisposableEffect
import dev.medra.app.data.Agent
import dev.medra.app.settings.AssistantSettings
import dev.medra.app.ui.chat.ChatViewModel

/**
 * What the app's page can do to Medra's home: put the app there, or take it off (the app stays), and add its widget. With
 * [pinToPhone] it can also ask the phone's own launcher for a shortcut, when Medra is not the launcher.
 */
class AppHomeActions(val add: (MedraApp) -> Unit, val remove: (String) -> Unit, val addWidget: ((MedraApp) -> Unit)? = null, val pinToPhone: ((MedraApp) -> Unit)? = null)

/**
 * One app, full screen in its own task, as an installed app is: its screen, drawn as the chat draws a screen, under a quiet
 * top bar with its icon and name, and what can be done to it. There is no way back in the bar: leaving it is the system's
 * back or Medra's bar, as with any app. A button of the screen logs an entry and the figures change where they are (the
 * number counts, the bar grows). The bin deletes, asking again in its own square; the menu puts it on Medra's home or takes
 * it off, adds its widget, pins it to the phone's launcher, pauses or resumes it, and opens what Medra's agents may do with
 * its data. Medra's face in the bar opens Medra with the app in context ([AppMedraSheet]), a conversation over the app that
 * reads, logs and changes it as Medra may; what it logs shows in the figures above while it answers.
 */
@Composable
fun MedraAppPage(viewModel: AppViewModel, onHome: Boolean, home: AppHomeActions, onDeleted: () -> Unit, modifier: Modifier = Modifier) {
  val look = LocalAppsSettings.current
  val state by viewModel.state.collectAsStateWithLifecycle()
  val reach by remember { Connection.shared().state }.collectAsStateWithLifecycle()
  val motion = LocalMotion.current
  val scroll = rememberScrollState()
  val detail = state.detail
  val app = detail?.app
  // Only the first screen comes in piece by piece; after an entry the pieces that are there change in place. Another app
  // under the same id comes in piece by piece again.
  val stagger = remember(app?.incarnation) { Stagger(motion.staggerMillis) }
  LaunchedEffect(state.notice) {
    if (state.notice != null) {
      delay(look.noticeMillis)
      viewModel.clearNotice()
    }
  }
  // A free-form part of the screen talks to this app: its data, its tools under the person's grants, its reminder.
  val sandboxHost = remember(detail) { detail?.let { appSandboxHost(it, viewModel) } ?: NoAppHost }
  val backdrop = backgroundOf(state.screen?.piece)
  // What sits over the bottom of the app: Medra with the app in context, or the answer about agents' changes. One at a time.
  var panel by rememberSaveable { mutableStateOf<String?>(null) }
  // Medra's conversation from this app: the one the app had when it was first opened here (the server remembers its
  // latest), until the person starts a new one. It is made the first time the face is tapped.
  var medraOpened by rememberSaveable { mutableStateOf(false) }
  var medraOn by rememberSaveable { mutableStateOf<String?>(null) }
  var medraFresh by rememberSaveable { mutableStateOf(0) }
  val appContext = LocalContext.current.applicationContext
  val medra: ChatViewModel? = if (medraOpened && app != null) {
    viewModel(key = "medra-${viewModel.id}-${medraOn ?: "new"}-$medraFresh") {
      ChatViewModel(appContext, medraOn, AssistantSettings().agent, tell = { change -> AppChanges.tell(change); if (change.id == viewModel.id) viewModel.agentChanged() }, app = viewModel.id, appName = app.name)
    }
  } else null
  val medraFace = medra?.agent?.collectAsStateWithLifecycle()?.value ?: Agent(AssistantSettings().agent, stringResource(R.string.app_name), "sparkles", "")
  val medraTurns = medra?.turns?.collectAsStateWithLifecycle()?.value.orEmpty()
  BackHandler(panel != null) { panel = null }
  // While the sheet is open, a question Medra asks needs no notification: the person is looking at it.
  DisposableEffect(medra, panel) {
    medra?.onScreen(panel == "medra")
    onDispose { medra?.onScreen(false) }
  }
  Box(modifier.fillMaxSize()) {
  if (backdrop != null) {
    CompositionLocalProvider(LocalSandboxHost provides sandboxHost, LocalSandboxBack provides (panel == null)) {
      ProvideLive(state.screen?.live) { SandboxBackdrop(backdrop) }
    }
  }
  Column(Modifier.fillMaxSize()) {
    StickyHeader(scrolled = scroll.value > 0) {
      Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!state.gone) MiniAppIcon(app?.icon ?: "layout-grid", 32.dp, paused = app?.paused == true)
        Column(Modifier.weight(1f)) {
          // Beside up to four actions the name has little room on a phone: it goes on to a second line before it fades.
          FadingLines(app?.name.orEmpty(), look.titleLines, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium))
          // With nothing to say under it, the name stays alone and centred beside the icon.
          val under = app?.let { listOfNotNull(kindLabel(it), stringResource(R.string.app_paused_label).takeIf { _ -> it.paused }).joinToString(" · ") }.orEmpty()
          if (under.isNotEmpty()) FadingText(under, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (app != null && detail?.live != null) RefreshButton(viewModel::refresh)
        if (app != null && detail != null && !state.gone) AppMedraButton(medraFace, appMedraState(medraTurns, medraFace)) {
          if (!medraOpened) {
            medraOn = detail.conversation
            medraOpened = true
          }
          panel = if (panel == "medra") null else "medra"
        }
        if (app != null) {
          // Deleting closes the page at once and offers Undo on the screen it goes back to; the app goes for good after it.
          val plan = removalPlan(RemovalKind.App)
          val removed = stringResource(plan.words, app.name)
          val removedDetail = plan.detail?.let { stringResource(it) }
          MedraButton(
            onClick = {
              Removals.shared.remove(RemovalKind.App, removed, removedDetail, hide = onDeleted, restore = {}, commit = { viewModel.deleteForGood() })
            },
            label = stringResource(R.string.app_delete),
            icon = "trash-2",
            variant = ButtonVariant.Ghost,
            size = ButtonSize.Sm,
          )
          PopoverMenu(
            label = stringResource(R.string.more),
            items = listOfNotNull(
              if (onHome) MenuItem(stringResource(R.string.remove_from_home), "circle-minus") { home.remove(app.id) }
              else MenuItem(stringResource(R.string.add_to_home), "house-plus") { home.add(app) },
              // Its widget always goes on Medra's home.
              home.addWidget?.let { add -> MenuItem(stringResource(R.string.add_widget_to_home), "layout-dashboard") { add(app) } },
              // A shortcut on the phone's own launcher, only when Medra is not the launcher (Medra's home is the one above).
              home.pinToPhone?.let { pin -> MenuItem(stringResource(R.string.add_to_phone_home), "smartphone") { pin(app) } },
              if (app.paused) MenuItem(stringResource(R.string.resume), "play") { viewModel.setPaused(false) }
              else MenuItem(stringResource(R.string.pause), "pause") { viewModel.setPaused(true) },
              // What the person allowed this app's parts (a host, a tool) can be taken back in one tap; each asks again.
              if (grantsOf(detail?.raw ?: kotlinx.serialization.json.JsonObject(emptyMap())).isNotEmpty()) MenuItem(stringResource(R.string.app_forget_answers), "lock") { viewModel.forgetAnswers() } else null,
            ),
          ) { lucide("ellipsis")?.let { Icon(it, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) } }
        }
      }
    }
    val whole = wholeScreenPart(state.screen?.piece).takeIf { app != null && !state.gone }
    if (whole != null) {
      // A screen that is one full part is the app itself: it takes all the room under the bar, edge to edge.
      Box(Modifier.weight(1f).fillMaxWidth()) {
        CompositionLocalProvider(LocalSandboxHost provides sandboxHost, LocalSandboxBack provides (panel == null)) {
          ProvideLive(state.screen?.live) { PieceSandbox(whole, fill = true) }
        }
      }
    } else Column(
      Modifier.weight(1f).fillMaxWidth().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      val piece = state.screen?.piece
      val making = state.making
      val words = liveWords()
      // While a live screen's next one is made, a shimmering line says so above the last one, which waits dimmed.
      AnimatedVisibility(making && piece != null, enter = disclosureIn(), exit = disclosureOut()) {
        StatusText(words.making, working = true, style = MaterialTheme.typography.labelMedium)
      }
      when {
        piece != null && app != null -> {
          // A paused app keeps its figures and takes no entries: it is shown dimmed, and says so above.
          val dim = if (app.paused) look.pausedAlpha else if (making) look.makingAlpha else 1f
          val alpha by animateFloatAsState(dim, if (motion.reduced) snap() else tween(look.dimMillis), label = "app dim")
          Box(Modifier.graphicsLayer { this.alpha = alpha }) {
            CompositionLocalProvider(LocalSandboxHost provides sandboxHost, LocalSandboxBack provides (panel == null), LocalHoistsBackground provides true) {
              ProvideLive(state.screen?.live) { ProvideTap(viewModel::tap) { ScreenIn(piece, animate = true, stagger = stagger) } }
            }
          }
        }
        state.gone -> EmptyState(stringResource(R.string.app_gone), icon = "trash-2", description = stringResource(R.string.app_gone_hint))
        // Without a connection the line at the top says so and the page is read again by itself; this is a server that failed.
        state.unreachable -> if (reach !is Reach.Unreachable) EmptyState(stringResource(R.string.app_unreachable), Modifier.pressTone { viewModel.load() }, icon = "cloud-off", description = stringResource(R.string.agents_unreachable_hint))
        else -> Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
          AppSkeleton()
          // A first live screen is made before it can be shown; a read that is quick says nothing.
          StatusText(words.making, working = true, delayMillis = look.makingHintDelayMillis, style = MaterialTheme.typography.labelMedium)
        }
      }
      val notice = state.notice
      AnimatedVisibility(notice != null || state.logging, enter = disclosureIn(), exit = disclosureOut()) {
        StatusText(notice?.text ?: stringResource(R.string.app_logging), working = state.logging, error = notice?.error == true, style = MaterialTheme.typography.labelMedium)
      }
      detail?.reminder?.let { r -> if (detail.live == null) ReminderRow(r, viewModel::setReminder) }
      val live = detail?.live
      if (live != null && !making) {
        // Where a note app says where its data is kept, a live app says when its screen is from, quietly, failed or not.
        liveLine(live, state.phase, words)?.let { line ->
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            lucide(if (state.phase == LivePhase.Failed) "cloud-off" else "clock")?.let { Icon(it, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            Meta(line)
          }
        }
      }
    }
  }
  if (app != null && detail != null) {
    Box(Modifier.align(Alignment.BottomCenter).imePadding()) {
      AnimatedVisibility(panel == "medra" && medra != null, enter = disclosureIn(), exit = disclosureOut()) {
        if (medra != null) {
          AppMedraSheet(
            medra,
            app.name,
            onNew = { medraOn = null; medraFresh++ },
            onClose = { panel = null },
            changed = viewModel::agentChanged,
          )
        }
      }
    }
  }
  }
}

/** What the app's free-form parts reach: this app's context and its tools, through the page's view model. */
private fun appSandboxHost(detail: MedraAppDetail, viewModel: AppViewModel): SandboxHost = object : SandboxHost {
  private val context = detail.sandboxContext()
  override fun context() = context
  override val app: String = detail.app.id
  override suspend fun tools(): kotlinx.serialization.json.JsonElement = context["grants"] ?: kotlinx.serialization.json.JsonArray(emptyList())
  override suspend fun call(tool: String, args: kotlinx.serialization.json.JsonObject) = viewModel.callTool(tool, args)
  override suspend fun grant(tool: String, allow: Boolean) = viewModel.grant(tool, allow)
}

/** The words of a live app's line, from the app's strings. */
@Composable
fun liveWords(): LiveWords =
  LiveWords(stringResource(R.string.app_live_making), stringResource(R.string.app_live_failed_with), stringResource(R.string.app_live_failed))

/**
 * Makes a live app's screen again now: an icon at rest that gathers while it works and widens into what happened, such
 * as "Updated" or, when the backend says it was refreshed a moment ago, how long to wait.
 */
@Composable
private fun RefreshButton(refresh: () -> Deferred<RefreshOutcome>) {
  val look = actionSettings()
  val scope = rememberCoroutineScope()
  var phase by remember { mutableStateOf(ActionPhase.Rest) }
  var after by remember { mutableStateOf("") }
  val label = stringResource(R.string.app_refresh)
  val working = stringResource(R.string.app_refreshing)
  val done = stringResource(R.string.app_refreshed)
  val failed = stringResource(R.string.app_refresh_failed)
  val offline = stringResource(R.string.app_refresh_unreachable)
  val wait = stringResource(R.string.app_refresh_wait)
  LaunchedEffect(phase) {
    if (phase == ActionPhase.Done || phase == ActionPhase.Failed) {
      delay(look.resultMillis.toLong())
      phase = ActionPhase.Rest
    }
  }
  ActionButtonFace(
    phase,
    ActionLabels(label, working, after, after),
    "refresh-cw",
    onClick = {
      if (phase.pressable()) {
        phase = ActionPhase.Working
        scope.launch {
          val outcome = refresh().await()
          after = when (outcome) {
            is RefreshOutcome.Made -> done
            is RefreshOutcome.TooSoon -> wait.format(outcome.seconds)
            RefreshOutcome.Unreachable -> offline
            RefreshOutcome.Failed -> failed
          }
          phase = if (outcome is RefreshOutcome.Made) ActionPhase.Done else ActionPhase.Failed
        }
      }
    },
    variant = ActionVariant.Ghost,
    size = ActionSize.Compact,
  )
}

/** The shape of an app's screen while it is read: a ring and a row of bars. */
@Composable
private fun AppSkeleton() {
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Skeleton(Modifier.size(136.dp), circle = true)
    Skeleton(Modifier.fillMaxWidth().height(112.dp))
    Skeleton(Modifier.fillMaxWidth(0.5f).height(40.dp))
  }
}
