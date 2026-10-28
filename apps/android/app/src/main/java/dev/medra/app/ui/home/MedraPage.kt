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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.HorizontalDivider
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
 * page, which the home's pages cannot take, pulls the page in with the finger; a swipe left on the page, Back or Home puts it
 * away. While [enabled] is false (the page is off, the home is zoomed out or icons are being chosen) nothing pulls it, so it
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
  BoxWithConstraints(modifier.fillMaxSize().onSizeChanged { state.widthPx = it.width.toFloat() }) {
    val width = constraints.maxWidth.toFloat()
    Box(Modifier.fillMaxSize().graphicsLayer { translationX = state.shown * width }.nestedScroll(pull)) { home() }
    if (state.isOpen) {
      Box(
        Modifier.fillMaxSize().testTag("medra-page")
          .graphicsLayer { translationX = -(1f - state.shown) * width }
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
 * The Medra page, a place to manage Medra laid out as the side menu of a chat app (docs/mockups/interactions/medra-page.html):
 * a search over everything on it and "Nueva conversación" at the top, then four groups of plain rows (conversations, agents,
 * routines, Medra's apps), each with its first few and "Ver más" when there are more, and at the bottom, always in sight, the
 * person's row, which opens Medra's settings.
 */
@Composable
fun MedraPage(data: MedraPageData, settings: MedraPageSettings, actions: MedraPageActions, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  var query by rememberSaveable { mutableStateOf("") }
  val words = LocalChatSettings.current.titleWords
  val sections = remember(data, query, settings, words) { medraPageSections(data, query, settings, words) }
  val title = stringResource(R.string.medra_page)
  val scroll = rememberScrollState()
  Column(
    modifier.fillMaxSize().background(colors.surface).semantics { paneTitle = title }
      .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
  ) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      SearchMorph(query, { query = it }, Modifier.weight(1f).testTag("medra-page-search"), label = stringResource(R.string.medra_page_search), tray = true)
      val newLabel = stringResource(R.string.new_conversation)
      Box(Modifier.size(48.dp).clip(CircleShape).background(colors.surfaceContainerHigh).pressTone(CircleShape, onClick = actions.onNew).semantics { contentDescription = newLabel }.testTag("medra-page-new"), contentAlignment = Alignment.Center) {
        lucide("square-pen")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurface) }
      }
    }
    Column(Modifier.weight(1f).fillMaxWidth().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      for (section in sections) PageGroup(section, actions)
      if (query.isNotBlank() && sections.isEmpty()) {
        Text(stringResource(R.string.medra_page_none, query.trim()), Modifier.padding(start = 12.dp, top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      }
      Spacer(Modifier.height(8.dp))
    }
    MeRow(data.me, actions.onSettings)
  }
}

/** A group: its name, its first rows, and "Ver más" when it holds more than it shows. */
@Composable
private fun PageGroup(section: PageSection, actions: MedraPageActions) {
  val colors = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth().testTag("medra-section-${section.kind.key}")) {
    Text(stringResource(kindName(section.kind)), Modifier.padding(start = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    for (item in section.items) PageRow(item) { actions.onOpen(targetOf(item)) }
    if (section.total > section.items.size) {
      Text(
        stringResource(R.string.medra_page_see_all),
        Modifier.clip(RoundedCornerShape(14.dp)).pressTone(RoundedCornerShape(14.dp)) { actions.onSeeAll(section.kind) }.heightIn(min = 40.dp).padding(horizontal = 12.dp, vertical = 10.dp).testTag("medra-see-all-${section.kind.key}"),
        style = MaterialTheme.typography.labelLarge,
        color = colors.onSurfaceVariant,
      )
    }
  }
}

internal fun kindName(kind: PageKind): Int = when (kind) {
  PageKind.Conversations -> R.string.conversations
  PageKind.Agents -> R.string.agents
  PageKind.Routines -> R.string.routines
  PageKind.Apps -> R.string.medra_page_apps
}

/**
 * One plain row of any kind, the side menu's way: a conversation is its title and when; an agent its small face (which is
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

/** The person's row at the foot of the page, always in sight: a face, their name and "Ajustes de Medra", which it opens. */
@Composable
private fun MeRow(name: String?, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val settingsWords = stringResource(R.string.medra_page_settings)
  Column(Modifier.fillMaxWidth()) {
    HorizontalDivider(thickness = 1.dp, color = colors.outlineVariant.copy(alpha = 0.35f))
    Row(
      Modifier.fillMaxWidth().heightIn(min = 64.dp).pressTone(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp).testTag("medra-page-me"),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(Modifier.size(36.dp).clip(CircleShape).background(colors.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        lucide("user")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
      }
      Column(Modifier.weight(1f)) {
        if (!name.isNullOrBlank()) FadingText(name, Modifier.fillMaxWidth(), MaterialTheme.typography.bodyLarge)
        FadingText(settingsWords, Modifier.fillMaxWidth(), if (name.isNullOrBlank()) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium, color = if (name.isNullOrBlank()) colors.onSurface else colors.onSurfaceVariant)
      }
      lucide("chevron-right")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
    }
  }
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
