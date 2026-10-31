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
 * What the app's page can do to Medra's home: put the app there, or take it off (the app stays), and add its widget. With
 * [pinToPhone] it can also ask the phone's own launcher for a shortcut, when Medra is not the launcher.
 */
class AppHomeActions(val add: (MedraApp) -> Unit, val remove: (String) -> Unit, val addWidget: ((MedraApp) -> Unit)? = null, val pinToPhone: ((MedraApp) -> Unit)? = null)

/**
 * One app, full screen in its own task, as an installed app is: its screen, drawn as the chat draws a screen, under a quiet
 * top bar with its icon and name, and what can be done to it. There is no way back in the bar: leaving it is the system's
 * back or Medra's bar, as with any app. A button of the screen logs an entry and the figures change where they are (the
 * number counts, the bar grows). The header holds only Medra and "…" ([appHeaderPlan]); the menu refreshes a live app,
 * puts it on Medra's home or takes it off, adds its widget, pins it to the phone's launcher, pauses or resumes it, takes
 * back what was allowed, and deletes it with Undo on the screen it goes back to. Medra's face in the bar opens Medra with the app in context ([AppMedraSheet]), a conversation over the app that
 * reads, logs and changes it as Medra may; what it logs shows in the figures above while it answers.
 */
@Composable
fun MedraAppPage(
  viewModel: AppViewModel,
  onHome: Boolean,
  home: AppHomeActions,
  onDeleted: () -> Unit,
  modifier: Modifier = Modifier,
  /** What of the page the status bar and the buttons cover when it is full screen (appPageFrame); zero when it is not. */
  bleed: androidx.compose.foundation.layout.PaddingValues = androidx.compose.foundation.layout.PaddingValues(0.dp),
  /** Whether the screen under the status bar reads as light, so the floating face and "…" take a dark ink; null until read. */
  topLight: Boolean? = null,
  /** Told how the page is framed now, so the window draws the buttons' gradient to match. */
  onFrame: (AppPageFrame) -> Unit = {},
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
  // How this page sits in the window (appPageFrame): with no header, the face and "…" float over the screen's top corner.
  val whole = wholeScreenPart(state.screen?.piece).takeIf { app != null && !state.gone }
  val frame = appPageFrame(appPageKind(phoneDrawn = false, wholePart = whole != null, hasScreen = state.screen?.piece != null, gone = state.gone, unreachable = state.unreachable), look)
  androidx.compose.runtime.SideEffect { onFrame(frame) }
  // The floating buttons' ink and halo follow how light the screen is under the status bar; until it is read, the theme's.
  val light = topLight ?: (MaterialTheme.colorScheme.background.luminance() > 0.5f)
  val ink = if (light) Color(0xFF1C1B1F) else Color.White
  val halo = (if (light) Color.White else Color.Black).copy(alpha = look.floatingHaloAlpha)
  val headerActions: @Composable (floating: Boolean) -> Unit = { floating ->
    val header = appHeaderPlan(
      AppHeaderFacts(
        loaded = app != null && detail != null,
        gone = state.gone,
        live = detail?.live != null,
        paused = app?.paused == true,
        onHome = onHome,
        canAddWidget = home.addWidget != null,
        canPinToPhone = home.pinToPhone != null,
        hasGrants = grantsOf(detail?.raw ?: kotlinx.serialization.json.JsonObject(emptyMap())).isNotEmpty(),
      ),
    )
    if (app != null && detail != null) {
      // Deleting closes the page at once and offers Undo on the screen it goes back to; the app goes for good after it.
      val removal = removalPlan(RemovalKind.App)
      val removed = stringResource(removal.words, app.name)
      val removedDetail = removal.detail?.let { stringResource(it) }
      val sayRefresh = stringResource(R.string.app_refresh)
      val sayAddToHome = stringResource(R.string.add_to_home)
      val sayRemoveFromHome = stringResource(R.string.remove_from_home)
      val sayAddWidget = stringResource(R.string.add_widget_to_home)
      val sayPinToPhone = stringResource(R.string.add_to_phone_home)
      val sayPause = stringResource(R.string.pause)
      val sayResume = stringResource(R.string.resume)
      val sayForget = stringResource(R.string.app_forget_answers)
      val sayDelete = stringResource(R.string.app_delete)
      val sayVersions = stringResource(R.string.app_versions)
      val sayDuplicate = stringResource(R.string.app_duplicate)
      fun item(action: AppAction): MenuItem? = when (action) {
        AppAction.Refresh -> MenuItem(sayRefresh, "refresh-cw") { viewModel.refreshAndSay() }
        AppAction.AddToHome -> MenuItem(sayAddToHome, "house-plus") { home.add(app) }
        AppAction.RemoveFromHome -> MenuItem(sayRemoveFromHome, "circle-minus") { home.remove(app.id) }
        // Its widget always goes on Medra's home.
        AppAction.AddWidget -> home.addWidget?.let { add -> MenuItem(sayAddWidget, "layout-dashboard") { add(app) } }
        // A shortcut on the phone's own launcher, only when Medra is not the launcher (Medra's home is the one above).
        AppAction.PinToPhone -> home.pinToPhone?.let { pin -> MenuItem(sayPinToPhone, "smartphone") { pin(app) } }
        // Its versions and a copy open over the bottom of the page, where Medra opens.
        AppAction.Versions -> MenuItem(sayVersions, "history") { viewModel.loadVersions(); panel = "versions" }
        AppAction.Duplicate -> MenuItem(sayDuplicate, "copy") { viewModel.loadCopyDefault(); panel = "copy" }
        AppAction.Pause -> MenuItem(sayPause, "pause") { viewModel.setPaused(true) }
        AppAction.Resume -> MenuItem(sayResume, "play") { viewModel.setPaused(false) }
        // What the person allowed this app's parts (a host, a tool) can be taken back in one tap; each asks again.
        AppAction.ForgetAnswers -> MenuItem(sayForget, "lock") { viewModel.forgetAnswers() }
        AppAction.Delete -> MenuItem(sayDelete, "trash-2") {
          Removals.shared.remove(RemovalKind.App, removed, removedDetail, hide = onDeleted, restore = {}, commit = { viewModel.deleteForGood() })
        }
        AppAction.Medra, AppAction.More -> null
      }
      for (action in header.bar) when (action) {
        AppAction.Medra -> FloatingHalo(floating, halo, frame.haloOverContent) { AppMedraButton(medraFace, appMedraState(medraTurns, medraFace)) {
          if (!medraOpened) {
            medraOn = detail.conversation
            medraOpened = true
          }
          panel = if (panel == "medra") null else "medra"
        } }
        AppAction.More -> FloatingHalo(floating, halo, frame.haloOverContent) {
          PopoverMenu(label = stringResource(R.string.more), items = header.menu.mapNotNull(::item), align = if (floating && look.floatingAtStart) PopoverAlign.Start else PopoverAlign.End) {
            lucide("ellipsis")?.let { Icon(it, null, Modifier.size(20.dp), tint = if (floating) ink else MaterialTheme.colorScheme.onSurfaceVariant) }
          }
        }
        else -> Unit
      }
    }
  }
  val controlsHeight = (look.floatingTopDp * 2 + 48).dp
  val controlsWidth = (look.floatingSideDp + 48 * 2).dp
  Column(Modifier.fillMaxSize()) {
    if (frame.header) StickyHeader(scrolled = scroll.value > 0) {
      Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!state.gone) MiniAppIcon(app?.icon ?: "layout-grid", 32.dp, paused = app?.paused == true, hue = app?.hue)
        Column(Modifier.weight(1f)) {
          // One line beside two actions, its end fading when it is long.
          FadingLines(app?.name.orEmpty(), look.titleLines, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium))
          // The kind only when it adds something (kindLabel); with nothing under it the name stays alone, centred by the icon.
          val under = app?.let { listOfNotNull(kindLabel(it, look), stringResource(R.string.app_paused_label).takeIf { _ -> it.paused }).joinToString(" · ") }.orEmpty()
          if (under.isNotEmpty()) FadingText(under, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        headerActions(false)
      }
    }
    if (whole != null) {
      // A screen that is one full part is the app itself: it takes all the room, edge to edge. Full screen, it goes under
      // the status bar and the buttons, and hears what they and the floating face and "…" cover (SandboxInsets).
      val insets = SandboxInsets(
        top = bleed.calculateTopPadding().value,
        bottom = bleed.calculateBottomPadding().value,
        controlsStart = if (frame.restsBelowControls && look.floatingAtStart) controlsWidth.value else 0f,
        controlsEnd = if (frame.restsBelowControls && !look.floatingAtStart) controlsWidth.value else 0f,
        controlsHeight = if (frame.restsBelowControls) controlsHeight.value else 0f,
      ).takeIf { frame.contentUnderBars } ?: SandboxInsets()
      Box(Modifier.weight(1f).fillMaxWidth()) {
        CompositionLocalProvider(LocalSandboxInsets provides insets) {
          ProvideAppScreen(state.screen?.live, sandboxHost, back = panel == null) { PieceSandbox(whole, fill = true) }
        }
        // An app routines fill: its part draws what it contains and its state; the phone adds the refresh's line.
        if (panel == null) FilledAppLine(state, onRefresh = viewModel::refreshAndSay, onWait = viewModel::keepAsIs, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = insets.bottom.dp), onNoticeGone = viewModel::clearNotice)
      }
    } else Column(
      // Full screen, the pieces scroll under the status bar and the buttons, and at rest start below the floating face and
      // "…" (restsBelowControls), so nothing to tap is under them until the person scrolls.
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
  // Over a page of pieces, what scrolls up fades out under the status bar and the floating buttons, in the page's tone,
  // as it does under the three buttons; a screen the app paints itself keeps its top in sight.
  if (frame.contentUnderBars && frame.scrimInTheme) {
    val tone = MaterialTheme.colorScheme.background
    Box(
      Modifier.align(Alignment.TopCenter).fillMaxWidth().height(bleed.calculateTopPadding() + controlsHeight)
        .background(Brush.verticalGradient(0f to tone.copy(alpha = look.barScrimThemeAlpha), 0.6f to tone.copy(alpha = look.barScrimThemeAlpha * 0.8f), 1f to Color.Transparent)),
    )
  }
  if (frame.floatingActions) {
    Row(
      Modifier.align(if (look.floatingAtStart) Alignment.TopStart else Alignment.TopEnd)
        .padding(top = bleed.calculateTopPadding() + look.floatingTopDp.dp, start = look.floatingSideDp.dp, end = look.floatingSideDp.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) { headerActions(true) }
  }
  if (app != null && detail != null) {
    // The panels rise from above the buttons, which may sit over the page.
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
 * A floating button over the screen: a soft halo behind it in [halo], so it reads on any background. Inside a header
 * ([floating] false) it is the button alone.
 */
@Composable
private fun FloatingHalo(floating: Boolean, halo: Color, withHalo: Boolean, content: @Composable () -> Unit) {
  if (!floating || !withHalo) return content()
  val reach = LocalAppsSettings.current.floatingHaloDp.dp
  Box(
    Modifier.size(48.dp).drawBehind {
      val r = size.minDimension / 2f + reach.toPx()
      drawCircle(Brush.radialGradient(0f to halo, 0.55f to halo.copy(alpha = halo.alpha * 0.6f), 1f to Color.Transparent, center = center, radius = r), radius = r)
    },
    contentAlignment = Alignment.Center,
  ) { content() }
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
