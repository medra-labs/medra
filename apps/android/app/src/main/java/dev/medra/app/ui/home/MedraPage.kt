package dev.medra.app.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.VerticalDivider
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.heading
import dev.medra.app.ui.components.FadingLines
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.shownTitle
import dev.medra.app.settings.MedraPageSettings
import dev.medra.app.ui.agents.AgentAvatar
import dev.medra.app.ui.agents.AgentStatus
import dev.medra.app.ui.agents.agentStatus
import dev.medra.app.ui.agents.scheduleText
import dev.medra.app.ui.agents.whenText
import dev.medra.app.ui.apps.MiniAppIcon
import dev.medra.app.ui.chat.LocalChatSettings
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.fields.SearchMorph
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * How far the Medra page is open, from 0 (the home) to 1 (the page), as a swipe moves it and as it settles. [show] and [hide]
 * move it on the one curve, from a widget's "Ver todo", Back or Home.
 */
@Stable
class MedraPageState internal constructor(private val scope: CoroutineScope) {
  var shown by mutableFloatStateOf(0f)
    private set
  internal var widthPx = 1f
  internal var settings = MedraPageSettings()
  internal var openMillis = 500
  internal var closeMillis = 300
  internal var density = 1f
  private var job: Job? = null

  /** The page is at least partly in sight. */
  val isOpen: Boolean get() = shown > 0f

  fun show() = settle(1f)

  fun hide() = settle(0f)

  /** Follows the finger: [px] to the right opens the page. */
  internal fun dragBy(px: Float) {
    job?.cancel()
    shown = (shown + px / widthPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
  }

  /** Let go at [velocity] (px per second, to the right is positive): it settles open or closed. */
  internal fun release(velocity: Float) = settle(settleTarget(shown, velocity / density, settings))

  private fun settle(to: Float) {
    job?.cancel()
    if (shown == to) return
    val millis = if (to > shown) openMillis else closeMillis
    job = scope.launch { animate(shown, to, animationSpec = tween(millis.coerceAtLeast(0), easing = MedraEase)) { v, _ -> shown = v } }
  }
}

/** Where the page settles when let go at [shown] with [dpPerSecond]: a quick swipe goes its way, a slow one past the share opens. */
internal fun settleTarget(shown: Float, dpPerSecond: Float, settings: MedraPageSettings): Float = when {
  dpPerSecond >= settings.flingDpPerSecond -> 1f
  dpPerSecond <= -settings.flingDpPerSecond -> 0f
  else -> if (shown >= settings.settleShare) 1f else 0f
}

@Composable
fun rememberMedraPageState(): MedraPageState {
  val scope = rememberCoroutineScope()
  val motion = LocalMotion.current
  val density = LocalDensity.current.density
  return remember(scope) { MedraPageState(scope) }.also {
    it.openMillis = if (motion.reduced) 0 else motion.openMillis
    it.closeMillis = if (motion.reduced) 0 else motion.closeMillis
    it.density = density
  }
}

/** The Medra page while it is there, for the home's page dots, which mark it with a hollow dot before the first page. */
val LocalMedraPage = compositionLocalOf<MedraPageState?> { null }

/**
 * The home with the Medra page at its left, as Google Discover or Samsung Free sit on Android. A swipe right on the first
 * page, which the home's pages cannot take, pulls the page in with the finger; a swipe left on the page (or one its rows
 * cannot take), Back or Home puts it away. While [enabled] is false (the page is off, the home is zoomed out or icons are being chosen) nothing pulls it, so it
 * is never one of the home's pages: it cannot be given items or removed.
 */
@Composable
fun MedraPageHost(
  state: MedraPageState,
  enabled: Boolean,
  settings: MedraPageSettings,
  page: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  home: @Composable () -> Unit,
) {
  state.settings = settings
  val on by rememberUpdatedState(enabled)
  LaunchedEffect(enabled) { if (!enabled) state.hide() }
  val pull = remember(state) {
    object : NestedScrollConnection {
      // Once the page is in sight it takes every sideways move, both ways, before the home's pages do.
      override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || !state.isOpen || available.x == 0f) return Offset.Zero
        state.dragBy(available.x)
        return Offset(available.x, 0f)
      }

      // What the first page could not take of a swipe to the right opens the page.
      override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || !on || available.x <= 0f) return Offset.Zero
        state.dragBy(available.x)
        return Offset(available.x, 0f)
      }

      override suspend fun onPreFling(available: Velocity): Velocity {
        if (!state.isOpen || state.shown >= 1f) return Velocity.Zero
        state.release(available.x)
        return Velocity(available.x, 0f)
      }
    }
  }
  // The page's rows slide sideways themselves: a swipe left that a row cannot take (it is at its end, or too short to move)
  // puts the page away, and while the page is part way, it takes the swipe both ways before the row does.
  val back = remember(state) {
    object : NestedScrollConnection {
      override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || state.shown >= 1f || available.x == 0f) return Offset.Zero
        state.dragBy(available.x)
        return Offset(available.x, 0f)
      }

      override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.x >= 0f) return Offset.Zero
        state.dragBy(available.x)
        return Offset(available.x, 0f)
      }

      override suspend fun onPreFling(available: Velocity): Velocity {
        if (state.shown >= 1f) return Velocity.Zero
        state.release(available.x)
        return Velocity(available.x, 0f)
      }
    }
  }
  BoxWithConstraints(modifier.fillMaxSize().onSizeChanged { state.widthPx = it.width.toFloat() }) {
    val width = constraints.maxWidth.toFloat()
    Box(Modifier.fillMaxSize().graphicsLayer { translationX = state.shown * width }.nestedScroll(pull)) { home() }
    if (state.isOpen) {
      Box(
        Modifier.fillMaxSize().testTag("medra-page")
          .graphicsLayer { translationX = -(1f - state.shown) * width }
          .nestedScroll(back)
          .draggable(rememberDraggableState { state.dragBy(it) }, Orientation.Horizontal, onDragStopped = { state.release(it) }),
      ) { page() }
    }
  }
  BackHandler(enabled = state.isOpen) { state.hide() }
}

/** What the page's taps do: open what was tapped ([targetOf]), "Ver más" of a kind, a new conversation and Medra's settings. */
class MedraPageActions(
  val onOpen: (PageTarget) -> Unit,
  val onSeeAll: (PageKind) -> Unit,
  val onSettings: () -> Unit,
  val onNew: () -> Unit = {},
)

/**
 * The Medra page, minimal and horizontal (docs/mockups/interactions/medra-page.html): at the top only a search over everything
 * on it and a gear that opens Medra's settings; then a row per kind that slides sideways, flat with thin lines between its
 * items and no cards: Conversaciones (ending in "Nueva"), Agentes, Rutinas and Apps de Medra, each with its first few and
 * "Ver más" in its header.
 */
@Composable
fun MedraPage(data: MedraPageData, settings: MedraPageSettings, actions: MedraPageActions, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  var query by rememberSaveable { mutableStateOf("") }
  val words = LocalChatSettings.current.titleWords
  val sections = remember(data, query, settings, words) { medraPageSections(data, query, settings, words) }
  val searching = query.isNotBlank()
  val title = stringResource(R.string.medra_page)
  val scroll = rememberScrollState()
  Column(
    modifier.fillMaxSize().background(colors.surface).semantics { paneTitle = title }
      .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
  ) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      SearchMorph(query, { query = it }, Modifier.weight(1f).testTag("medra-page-search"), label = stringResource(R.string.medra_page_search), tray = true)
      val gearLabel = stringResource(R.string.medra_page_settings)
      Box(Modifier.size(48.dp).clip(CircleShape).background(colors.surfaceContainerHigh).pressTone(CircleShape, onClick = actions.onSettings).semantics { contentDescription = gearLabel }.testTag("medra-page-settings"), contentAlignment = Alignment.Center) {
        lucide("settings")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurface) }
      }
    }
    Column(Modifier.weight(1f).fillMaxWidth().scrollIndicator(scroll).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(22.dp)) {
      for (section in sections) PageStrip(section, searching, settings, actions)
      if (searching && sections.isEmpty()) {
        Text(stringResource(R.string.medra_page_none, query.trim()), Modifier.padding(start = 20.dp, top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      }
      Spacer(Modifier.height(16.dp))
    }
  }
}

/** A row of one kind: its name with "Ver más" in the header, and its first items side by side, sliding sideways. */
@Composable
private fun PageStrip(section: PageSection, searching: Boolean, settings: MedraPageSettings, actions: MedraPageActions) {
  val colors = MaterialTheme.colorScheme
  val kind = section.kind
  // Conversations and routines are words with a thin line between them; agents and apps are faces side by side.
  val lined = kind == PageKind.Conversations || kind == PageKind.Routines
  Column(Modifier.fillMaxWidth().testTag("medra-section-${kind.key}")) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(kindName(kind)), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
      if (seesMore(section, searching)) {
        Text(
          stringResource(R.string.medra_page_see_all),
          Modifier.clip(RoundedCornerShape(14.dp)).pressTone(RoundedCornerShape(14.dp)) { actions.onSeeAll(kind) }.heightIn(min = 40.dp).padding(horizontal = 12.dp, vertical = 10.dp).testTag("medra-see-all-${kind.key}"),
          style = MaterialTheme.typography.labelLarge,
          color = colors.onSurfaceVariant,
        )
      } else Spacer(Modifier.height(40.dp))
    }
    LazyRow(
      Modifier.fillMaxWidth().testTag("medra-strip-${kind.key}"),
      contentPadding = PaddingValues(horizontal = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(if (lined) 0.dp else 6.dp),
      verticalAlignment = Alignment.Top,
    ) {
      // No keys: a row that fills in after it was drawn with only "Nueva" stays at its start instead of following "Nueva" to
      // the end.
      itemsIndexed(section.items) { i, item ->
        Row(Modifier.height(IntrinsicSize.Min)) {
          if (lined && i > 0) VerticalDivider(Modifier.padding(vertical = 6.dp), thickness = 1.dp, color = colors.outlineVariant.copy(alpha = 0.35f))
          PageTile(item, settings) { actions.onOpen(targetOf(item)) }
        }
      }
      if (endsInNew(kind, searching)) item {
        Row(Modifier.height(IntrinsicSize.Min).padding(start = if (section.items.isEmpty()) 0.dp else 8.dp)) { NewTile(settings, actions.onNew) }
      }
    }
  }
}

/**
 * One item in its row: a conversation is its title on up to two lines and when; a routine its name and when it wakes next or
 * "en pausa", dimmed while paused; an agent its face, which is its state (the working one breathes violet), with its name
 * under it; an app its icon and name.
 */
@Composable
private fun PageTile(item: PageItem, settings: MedraPageSettings, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val words = LocalChatSettings.current.titleWords
  val shape = RoundedCornerShape(14.dp)
  val tap = Modifier.clip(shape).pressTone(shape, onClick = onClick).testTag("medra-row-${item.id}")
  when (item) {
    is PageItem.Talk, is PageItem.Wake -> {
      val dim = item is PageItem.Wake && item.routine.paused
      val name = if (item is PageItem.Talk) item.conversation.shownTitle(words) else (item as PageItem.Wake).routine.name
      val time = when (item) {
        is PageItem.Talk -> timeLabel(item.conversation.updated)
        is PageItem.Wake -> when {
          item.routine.paused -> stringResource(R.string.medra_page_agent_paused)
          item.routine.next != null -> whenText(item.routine.next)
          else -> item.routine.schedule?.let { scheduleText(it) }.orEmpty()
        }
        else -> ""
      }
      Column(
        tap.widthIn(min = settings.tileMinDp.dp, max = settings.tileMaxDp.dp).heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.SpaceBetween,
      ) {
        val lines = if (item is PageItem.Talk) settings.titleLines else 1
        FadingLines(name, lines, style = MaterialTheme.typography.bodyMedium, color = if (dim) colors.onSurfaceVariant else colors.onSurface)
        Meta(time, Modifier.padding(top = 6.dp), color = if (dim) colors.outline else colors.onSurfaceVariant)
      }
    }
    is PageItem.Helper, is PageItem.Made -> {
      val face = settings.faceDp.dp
      Column(tap.width(face + 20.dp).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        when (item) {
          is PageItem.Helper -> AgentAvatar(item.agent, face)
          is PageItem.Made -> MiniAppIcon(item.app.icon, face, paused = item.app.paused, tone = colors.surfaceContainerHigh, hue = item.app.hue)
          else -> Unit
        }
        val name = if (item is PageItem.Helper) item.agent.name else (item as PageItem.Made).app.name
        FadingText(name, Modifier.padding(top = 6.dp), MaterialTheme.typography.labelMedium, color = if (item is PageItem.Helper) colors.onSurface else colors.onSurfaceVariant, textAlign = TextAlign.Center)
      }
    }
  }
}

/** The end of the Conversations row: "Nueva" in a quiet dashed outline, which starts a conversation. */
@Composable
private fun NewTile(settings: MedraPageSettings, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(14.dp)
  val label = stringResource(R.string.new_conversation)
  val line = colors.outlineVariant
  Row(
    Modifier.padding(vertical = 2.dp).fillMaxHeight().heightIn(min = 60.dp).widthIn(min = (settings.tileMinDp * 3 / 4).dp)
      .drawBehind {
        val r = 14.dp.toPx()
        drawRoundRect(line, cornerRadius = CornerRadius(r), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))))
      }
      .clip(shape).pressTone(shape, onClick = onClick).semantics { contentDescription = label }
      .padding(horizontal = 16.dp).testTag("medra-page-new"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
  ) {
    lucide("plus")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
    Text(stringResource(R.string.medra_page_new), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
  }
}

internal fun kindName(kind: PageKind): Int = when (kind) {
  PageKind.Conversations -> R.string.conversations
  PageKind.Agents -> R.string.agents
  PageKind.Routines -> R.string.routines
  PageKind.Apps -> R.string.medra_page_apps
}

/**
 * One plain row of any kind, as the drawer's search lists what it found besides apps: a conversation is its title and when; an agent its small face (which is
 * its state, so the working one breathes violet) and its name, with its state in a word unless it is at rest; a routine and
 * an app a small icon and the name, the routine with when it wakes next or "en pausa", dimmed while paused.
 */
@Composable
internal fun PageRow(item: PageItem, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val words = LocalChatSettings.current.titleWords
  val dim = item is PageItem.Wake && item.routine.paused
  Row(
    Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).pressTone(RoundedCornerShape(14.dp), onClick = onClick)
      .padding(horizontal = 12.dp, vertical = 8.dp).testTag("medra-row-${item.id}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    when (item) {
      is PageItem.Helper -> AgentAvatar(item.agent, 28.dp)
      is PageItem.Wake -> IconTile("alarm-clock", dim)
      is PageItem.Made -> MiniAppIcon(item.app.icon, 28.dp, paused = item.app.paused, hue = item.app.hue)
      is PageItem.Talk -> Unit
    }
    val name = when (item) {
      is PageItem.Talk -> item.conversation.shownTitle(words)
      is PageItem.Helper -> item.agent.name
      is PageItem.Wake -> item.routine.name
      is PageItem.Made -> item.app.name
    }
    FadingText(name, Modifier.weight(1f), MaterialTheme.typography.bodyLarge, color = if (dim) colors.onSurfaceVariant else colors.onSurface)
    when (item) {
      is PageItem.Talk -> Meta(timeLabel(item.conversation.updated))
      is PageItem.Helper -> agentStatus(item.agent).takeIf { it != AgentStatus.Idle }?.let { status ->
        // The violet says an agent is at work here; any other state stays grey.
        Text(stringResource(stateWord(status)), style = MaterialTheme.typography.labelSmall, color = if (status == AgentStatus.Working) AgentLight else colors.onSurfaceVariant)
      }
      is PageItem.Wake -> Meta(
        when {
          item.routine.paused -> stringResource(R.string.medra_page_agent_paused)
          item.routine.next != null -> whenText(item.routine.next)
          else -> item.routine.schedule?.let { scheduleText(it) }.orEmpty()
        },
      )
      is PageItem.Made -> Unit
    }
  }
}

/** The light tint of the agents' violet, for "trabajando". */
private val AgentLight = androidx.compose.ui.graphics.Color(0xFFC4B5FA)

@Composable
private fun IconTile(icon: String, dim: Boolean) {
  val colors = MaterialTheme.colorScheme
  Box(Modifier.size(28.dp).clip(RoundedCornerShape(9.dp)).background(colors.surfaceContainerHigh), contentAlignment = Alignment.Center) {
    lucide(icon)?.let { Icon(it, null, Modifier.size(16.dp), tint = if (dim) colors.outline else colors.onSurfaceVariant) }
  }
}

internal fun stateWord(status: AgentStatus): Int = when (status) {
  AgentStatus.Working -> R.string.medra_page_agent_working
  AgentStatus.Waiting -> R.string.medra_page_agent_waiting
  AgentStatus.Failed -> R.string.medra_page_agent_failed
  AgentStatus.Paused -> R.string.medra_page_agent_paused
  AgentStatus.Idle -> R.string.medra_page_agent_idle
}


internal fun timeLabel(millis: Long, today: LocalDate = LocalDate.now()): String {
  val at = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
  return if (at.toLocalDate() == today) at.format(DateTimeFormatter.ofPattern("HH:mm")) else at.format(DateTimeFormatter.ofPattern("d MMM"))
}

/** Reads [index] each time the page comes into sight, so what it shows is fresh. */
@Composable
fun RefreshWhenShown(state: MedraPageState, index: MedraIndex) {
  LaunchedEffect(state, index) {
    snapshotFlow { state.isOpen }.collect { if (it) runCatching { index.refresh() } }
  }
}
