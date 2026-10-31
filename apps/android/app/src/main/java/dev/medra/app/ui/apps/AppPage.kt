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
import androidx.compose.foundation.background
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
import dev.medra.app.ui.motion.PopoverAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.drawBehind
import dev.medra.app.ui.render.sandbox.SandboxInsets
import dev.medra.app.ui.render.sandbox.LocalSandboxInsets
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
 * One app, full screen in its own task, as an installed app is: its screen, drawn as the chat draws a screen, with only
 * the agent's face floating in a top corner and the home line at the bottom, as an iPhone draws an app (docs/DECISIONS.md,
 * "Inside an app, Medra's chrome is the iPhone's"). Leaving it is the home line or the system's back. A button of the
 * screen logs an entry and the figures change where they are (the number counts, the bar grows). What can be done to the
 * app (refresh, its widget, versions, a copy, pause, what was allowed, delete) is on its icon's long press
 * ([appActionsPlan]); the ones that need the page ([appActionOpensPage]) open it with [requested], which it does once its
 * app is read and then tells [onRequested]. The face opens Medra with the app in context ([AppMedraSheet]), a conversation
 * over the app that reads, logs and changes it as Medra may; what it logs shows in the figures above while it answers.
 */
@Composable
fun MedraAppPage(
  viewModel: AppViewModel,
  modifier: Modifier = Modifier,
  /** What of the page the status bar and the home line cover when it is full screen (appPageFrame); zero when it is not. */
  bleed: androidx.compose.foundation.layout.PaddingValues = androidx.compose.foundation.layout.PaddingValues(0.dp),
  /** Told how the page is framed now, so the window places the home line to match. */
  onFrame: (AppPageFrame) -> Unit = {},
  /** What the app's icon menu opened the page to do; null for a plain opening. */
  requested: AppAction? = null,
  onRequested: () -> Unit = {},
) {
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
    ProvideAppScreen(state.screen?.live, sandboxHost, back = panel == null) { SandboxBackdrop(backdrop) }
  }
  // How this page sits in the window (appPageFrame): with no header, the agent's face floats alone over the top corner.
  val whole = wholeScreenPart(state.screen?.piece).takeIf { app != null && !state.gone }
  val frame = appPageFrame(appPageKind(phoneDrawn = false, wholePart = whole != null, hasScreen = state.screen?.piece != null, gone = state.gone, unreachable = state.unreachable), look)
  androidx.compose.runtime.SideEffect { onFrame(frame) }
  // What the app's icon menu opened the page to do, once the app is read: refresh it, or open its versions or a copy.
  val loaded = app != null && detail != null
  LaunchedEffect(requested, loaded) {
    val action = requested ?: return@LaunchedEffect
    if (!loaded) return@LaunchedEffect
    when (action) {
      AppAction.Refresh -> if (detail?.live != null) viewModel.refreshAndSay()
      AppAction.Versions -> { viewModel.loadVersions(); panel = "versions" }
      AppAction.Duplicate -> { viewModel.loadCopyDefault(); panel = "copy" }
      else -> Unit
    }
    onRequested()
  }
  // The face, with no halo and no shadow: Medra over this app, in what it is doing. Nothing shows until the app is read.
  val face: @Composable () -> Unit = {
    if (app != null && detail != null && !state.gone) AppMedraButton(medraFace, appMedraState(medraTurns, medraFace)) {
      if (!medraOpened) {
        medraOn = detail.conversation
        medraOpened = true
      }
      panel = if (panel == "medra") null else "medra"
    }
  }
  val corner = faceCorner(frame, look)
  val controlsHeight = corner.height.dp
  Column(Modifier.fillMaxSize()) {
    if (frame.header) StickyHeader(scrolled = scroll.value > 0) {
      Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!state.gone) MiniAppIcon(app?.icon ?: "layout-grid", 32.dp, paused = app?.paused == true, hue = app?.hue)
        Column(Modifier.weight(1f)) {
          // One line beside the face, its end fading when it is long.
          FadingLines(app?.name.orEmpty(), look.titleLines, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium))
          // The kind only when it adds something (kindLabel); with nothing under it the name stays alone, centred by the icon.
          val under = app?.let { listOfNotNull(kindLabel(it, look), stringResource(R.string.app_paused_label).takeIf { _ -> it.paused }).joinToString(" · ") }.orEmpty()
          if (under.isNotEmpty()) FadingText(under, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        face()
      }
    }
    if (whole != null) {
      // A screen that is one full part is the app itself: it takes all the room, edge to edge. Full screen, it goes under
      // the status bar and the home line, and hears what they and the floating face cover (SandboxInsets).
      val insets = SandboxInsets(
        top = bleed.calculateTopPadding().value,
        bottom = bleed.calculateBottomPadding().value,
        controlsStart = corner.start,
        controlsEnd = corner.end,
        controlsHeight = corner.height,
      ).takeIf { frame.contentUnderBars } ?: SandboxInsets()
      Box(Modifier.weight(1f).fillMaxWidth()) {
        CompositionLocalProvider(LocalSandboxInsets provides insets) {
          ProvideAppScreen(state.screen?.live, sandboxHost, back = panel == null) { PieceSandbox(whole, fill = true) }
        }
        // An app routines fill: its part draws what it contains and its state; the phone adds the refresh's line.
        if (panel == null) FilledAppLine(state, onRefresh = viewModel::refreshAndSay, onWait = viewModel::keepAsIs, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = insets.bottom.dp), onNoticeGone = viewModel::clearNotice)
      }
    } else Column(
      // Full screen, the pieces scroll under the status bar and the home line, and at rest start below the floating face
      // (restsBelowControls), so nothing to tap is under it until the person scrolls.
      Modifier.weight(1f).fillMaxWidth().scrollIndicator(scroll).verticalScroll(scroll)
        .padding(top = if (frame.restsBelowControls) bleed.calculateTopPadding() + controlsHeight else 0.dp, bottom = bleed.calculateBottomPadding())
        .padding(horizontal = 20.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      val piece = state.screen?.piece
      val making = state.making
      val words = liveWords()
      // While a live screen's next one is made, a shimmering line says so above the last one, which waits dimmed.
      AnimatedVisibility(making && piece != null, enter = disclosureIn(), exit = disclosureOut()) {
        StatusText(words.making, working = true, style = MaterialTheme.typography.labelMedium)
      }
      // Without the header that said so, a paused app says it above its screen.
      if (!frame.header && app?.paused == true) Meta(stringResource(R.string.app_paused_label))
      when {
        piece != null && app != null -> {
          // A paused app keeps its figures and takes no entries: it is shown dimmed, and says so above.
          val dim = if (app.paused) look.pausedAlpha else if (making) look.makingAlpha else 1f
          val alpha by animateFloatAsState(dim, if (motion.reduced) snap() else tween(look.dimMillis), label = "app dim")
          Box(Modifier.graphicsLayer { this.alpha = alpha }) {
            ProvideAppScreen(state.screen?.live, sandboxHost, back = panel == null, tap = viewModel::tap, hoisted = true) { ScreenIn(piece, animate = true, stagger = stagger) }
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
  // Over a page of pieces, what scrolls up fades out under the status bar and the face, in the page's tone, so the status
  // bar reads; a screen the app paints itself keeps its top in sight.
  if (frame.contentUnderBars && frame.topFade) {
    val tone = MaterialTheme.colorScheme.background
    Box(
      Modifier.align(Alignment.TopCenter).fillMaxWidth().height(bleed.calculateTopPadding() + controlsHeight)
        .background(Brush.verticalGradient(0f to tone.copy(alpha = look.topFadeAlpha), 0.6f to tone.copy(alpha = look.topFadeAlpha * 0.8f), 1f to Color.Transparent)),
    )
  }
  if (frame.floatingFace) {
    Box(
      Modifier.align(if (look.floatingAtStart) Alignment.TopStart else Alignment.TopEnd)
        .padding(top = bleed.calculateTopPadding() + look.floatingTopDp.dp, start = look.floatingSideDp.dp, end = look.floatingSideDp.dp),
    ) { face() }
  }
  if (app != null && detail != null) {
    // The panels rise from above the home line, which may sit over the page.
    Box(Modifier.align(Alignment.BottomCenter).padding(bottom = bleed.calculateBottomPadding()).imePadding()) {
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
      AnimatedVisibility(panel == "versions", enter = disclosureIn(), exit = disclosureOut()) {
        VersionsPanel(state, onRestore = viewModel::restore, onRetry = viewModel::loadVersions, onClose = { panel = null })
      }
      val pageContext = LocalContext.current
      AnimatedVisibility(panel == "copy", enter = disclosureIn(), exit = disclosureOut()) {
        DuplicatePanel(state, app.name, onDuplicate = { data ->
          // The copy's name ("Agua (copia)") is said in the language the person reads the phone in.
          val language = pageContext.resources.configuration.locales[0]?.language
          viewModel.duplicate(data, language) { copy ->
            panel = null
            AppLaunch.open(pageContext, copy.id)
          }
        }, onClose = { panel = null })
      }
    }
  }
  }
}

/**
 * What an app's screen is drawn inside, wherever it is drawn: its page, or its widget on Medra's home. Its parts reach the
 * app through [host], its pieces change the screen's variables through [live], and a press goes to [tap]. [back] lets a
 * part close what it has open before Back leaves; [hoisted] says a background part is drawn behind the screen by the caller.
 */
@Composable
internal fun ProvideAppScreen(
  live: dev.medra.app.data.LiveHandle?,
  host: SandboxHost,
  back: Boolean,
  tap: ((String) -> Unit)? = null,
  hoisted: Boolean = false,
  content: @Composable () -> Unit,
) {
  CompositionLocalProvider(LocalSandboxHost provides host, LocalSandboxBack provides back, LocalHoistsBackground provides hoisted) {
    ProvideLive(live) { if (tap != null) ProvideTap(tap, content) else content() }
  }
}

/** What the app's free-form parts reach: this app's context and its tools, through the page's view model. */
internal fun appSandboxHost(detail: MedraAppDetail, viewModel: AppViewModel, extra: kotlinx.serialization.json.JsonObject? = null): SandboxHost = object : SandboxHost {
  // [extra] is what the place drawing it adds: a widget on the home its look (`widget`, [widgetContext]).
  private val context = extra?.let { kotlinx.serialization.json.JsonObject(detail.sandboxContext() + it) } ?: detail.sandboxContext()
  override fun context() = context
  override val app: String = detail.app.id
  override suspend fun tools(): kotlinx.serialization.json.JsonElement = context["grants"] ?: kotlinx.serialization.json.JsonArray(emptyList())
  override suspend fun call(tool: String, args: kotlinx.serialization.json.JsonObject) = viewModel.callTool(tool, args)
  override suspend fun grant(tool: String, allow: Boolean) = viewModel.grant(tool, allow)
  // The app's own page lists what it reads, with each app's name (`reads`); otherwise the person's apps are asked.
  override suspend fun appName(id: String): String? = readName(detail.raw, id) ?: viewModel.appName(id)
  override suspend fun capability(id: String): dev.medra.app.phone.CapGrant? = viewModel.capability(id)
}

/** The name of app [id] among what an app's page says it reads (`reads`: `[{app, name, tool, permission}]`). */
internal fun readName(raw: kotlinx.serialization.json.JsonObject, id: String): String? =
  (raw["reads"] as? kotlinx.serialization.json.JsonArray).orEmpty().firstNotNullOfOrNull { r ->
    val o = r as? kotlinx.serialization.json.JsonObject ?: return@firstNotNullOfOrNull null
    fun t(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
    t("name")?.takeIf { t("app") == id && it.isNotBlank() }
  }

/** The words of a live app's line, from the app's strings. */
@Composable
fun liveWords(): LiveWords =
  LiveWords(stringResource(R.string.app_live_making), stringResource(R.string.app_live_failed_with), stringResource(R.string.app_live_failed))

/** The shape of an app's screen while it is read: a ring and a row of bars. */
@Composable
private fun AppSkeleton() {
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Skeleton(Modifier.size(136.dp), circle = true)
    Skeleton(Modifier.fillMaxWidth().height(112.dp))
    Skeleton(Modifier.fillMaxWidth(0.5f).height(40.dp))
  }
}
