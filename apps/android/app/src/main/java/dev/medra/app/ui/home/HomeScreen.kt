package dev.medra.app.ui.home

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import dev.medra.app.ui.motion.LocalHeldMenus
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import dev.medra.app.R
import dev.medra.app.data.AppEntry
import dev.medra.app.data.MedraApp
import dev.medra.app.ui.apps.MiniAppIcon
import dev.medra.app.ui.apps.appOriginKey
import dev.medra.app.ui.motion.MenuItem
import dev.medra.app.ui.motion.PopoverMenu
import dev.medra.app.ui.motion.opensFrom
import dev.medra.app.settings.DayCardPlace
import dev.medra.app.settings.HomeSettings
import dev.medra.app.ui.actions.Hint
import dev.medra.app.ui.components.AskTray
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.motion.ScreenWipe
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.askBarOrigin
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.rememberScreenWipe
import dev.medra.app.ui.motion.sharedAskBar
import dev.medra.app.ui.motion.tweenOrSnap
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** What the home asks the person's choices to do, so the screen holds none of the state itself. */
@Stable
class HomeActions(
  val onOpen: (AppEntry) -> Unit,
  val onEditing: (Boolean) -> Unit,
  val onSelect: (String?) -> Unit,
  val onMove: (id: String, page: Int, index: Int) -> Unit,
  val onShift: (id: String, delta: Int) -> Unit,
  val onRemove: (String) -> Unit,
  val onToDock: (String) -> Unit,
  val onFromDock: (String) -> Unit,
  val onInfo: (AppEntry) -> Unit,
  val onUninstall: (AppEntry) -> Unit,
  /** Puts one of the Medra apps on the home, from the edit mode. */
  val onAddMini: (MedraApp) -> Unit = {},
  /** Holds the menu open at an app's icon, whose box on screen (in the root's coordinates) is given. */
  val onMenu: (AppEntry, Rect) -> Unit = { _, _ -> },
)

/** The home screen: Medra's Today page, then the pages of apps the person made, side by side. The dock belongs to the navigation, which folds it. */
@Composable
fun HomeScreen(
  model: HomeModel,
  editing: Boolean,
  selected: String?,
  settings: HomeSettings,
  actions: HomeActions,
  revealPage: Flow<Int>,
  wobble: State<Float>?,
  onAsk: () -> Unit,
  onScenarios: () -> Unit,
  onConversations: () -> Unit = {},
  onAgents: () -> Unit = {},
  onServer: () -> Unit = {},
  modifier: Modifier = Modifier,
  dayCard: (@Composable (Modifier) -> Unit)? = null,
  dayCardPlace: DayCardPlace = DayCardPlace.UnderGreeting,
  /** The Medra apps the person has, for the edit mode to put on the home the ones that are not there yet. */
  minis: List<MedraApp> = emptyList(),
  /** The widgets the edit mode's Add menu offers: Medra's own first, then a way to the other apps' widgets. */
  widgetOffers: List<WidgetOffer> = emptyList(),
  /** The drawer, which a swipe up on the pages (or on Today, below the Ask tray) pulls up with the finger. */
  drawer: DrawerSheetState? = null,
) {
  val cols = settings.appColumns.coerceAtLeast(1)
  val rows = settings.pageRows.coerceAtLeast(1)
  val cap = settings.pageCapacity
  val density = LocalDensity.current
  val haptic = LocalHapticFeedback.current
  val motion = LocalMotion.current
  // The home stays where it is while the conversation's box grows out of the bar over it: what is around the bar only steps
  // aside quietly (a little less opaque), so the box is seen leaving the bar and landing back on it.
  val wipe = rememberScreenWipe()
  val menus = LocalHeldMenus.current
  val todayScroll = rememberScrollState()
  val slopPx = with(density) { settings.drawer.pullSlopDp.dp.toPx() }

  var drag by remember { mutableStateOf<Drag?>(null) }
  val layout = model.layout
  val latestLayout by rememberUpdatedState(layout)
  val latestEditing by rememberUpdatedState(editing)
  val shown by remember(layout) {
    derivedStateOf {
      val d = drag
      if (d == null || d.page < 0) layout else layout.move(d.app.packageName, d.page, d.index, cap, dropEmpty = false)
    }
  }
  val appPages = shown.pages.map { page -> page.mapNotNull { item -> if (item is HomeItem.Widget) PageThing.Hosted(item) else model.entries[item.id]?.let { PageThing.Icon(it) } } }
  // While editing there is always one empty page after the last, to drop an icon on to start a new one.
  val pageCount = 1 + appPages.size + if (editing) 1 else 0
  val count by rememberUpdatedState(pageCount)
  val pagerState = rememberPagerState { count }
  val host = remember { DragHost() }

  fun retarget(d: Drag) {
    val page = pagerState.currentPage
    if (page < 1 || pagerState.isScrollInProgress) return
    val b = host.bounds[page] ?: return
    val local = d.pointer + host.rootPos - b.origin
    val ap = page - 1
    val others = latestLayout.pages.getOrNull(ap)?.filter { it.id != d.app.packageName }.orEmpty()
    d.page = ap
    // With widgets on the page, a place is counted by the items that start before it, not by its number.
    val slot = slotAt(local.x, local.y, b.width, b.rowPx, cols, rows, cols * rows)
    d.index = indexAt(pack(others, cols, rows).filterNotNull(), slot / cols, slot % cols, cols).coerceIn(0, others.size)
  }

  fun drop(d: Drag) {
    val id = d.app.packageName
    if (d.page < 0 || latestLayout.move(id, d.page, d.index, cap) == latestLayout) {
      drag = null
      return
    }
    actions.onMove(id, d.page, d.index)
    // The picture stays as it is until the new layout arrives, so the icon does not flash back where it was.
    d.dropped = true
  }

  LaunchedEffect(layout) { drag?.let { if (it.dropped) drag = null } }
  LaunchedEffect(Unit) { revealPage.collect { pagerState.animateScrollToPage(it.coerceIn(0, pagerState.pageCount - 1)) } }
  LaunchedEffect(editing) {
    if (editing && pagerState.currentPage == 0 && pagerState.pageCount > 1) pagerState.animateScrollToPage(1)
  }
  LaunchedEffect(pagerState.settledPage) { drag?.let { if (!it.dropped) retarget(it) } }
  // An icon held at the edge of the screen turns the page, once it has waited there.
  val holding = drag != null
  LaunchedEffect(holding) {
    if (!holding) return@LaunchedEffect
    val dwell = EdgeDwell(settings.edgeDwellMillis.toLong())
    val zone = with(density) { settings.edgeZoneDp.dp.toPx() }
    while (true) {
      delay(40)
      val d = drag ?: break
      if (d.dropped) break
      val turn = dwell.step(edgeOf(d.pointer.x, host.rootWidth, zone), System.nanoTime() / 1_000_000) ?: continue
      val to = pagerState.currentPage + if (turn == Edge.Left) -1 else 1
      // Today is not a place to leave an app: the pages of apps are 1 and up.
      // Past the last page of apps there is one page to start a new one on, and no more: turning does not make pages forever.
      val last = 1 + latestLayout.pages.size
      if (to in 1..minOf(last, pagerState.pageCount - 1) && !pagerState.isScrollInProgress) pagerState.animateScrollToPage(to)
    }
  }
  BackHandler(enabled = editing) { actions.onEditing(false) }

  val env = remember(settings, actions) { PageEnv(settings, actions) }

  Box(
    modifier.fillMaxSize()
      .onGloballyPositioned { host.rootPos = it.positionInRoot(); host.rootWidth = it.size.width.toFloat() }
      .pointerInput(Unit) {
        // The drag is followed here, above the pages, because the icon changes pages (and so leaves the composition it was
        // pressed in) while the finger is still down. It looks first and takes the moves only once an icon was lifted.
        awaitEachGesture {
          val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
          host.last = down.position
          while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            host.last = change.position
            val d = drag
            if (d != null && d.armed) {
              // Held without editing: the menu is open at the icon. Letting go keeps it; moving away starts the edit and the move.
              if (!change.pressed) drag = null
              else if ((change.position - d.start).getDistance() > slopPx) {
                d.armed = false
                menus?.dismiss()
                actions.onEditing(true)
                change.consume()
                d.pointer = change.position
                retarget(d)
              }
            } else if (d != null && !d.dropped) {
              change.consume()
              d.pointer = change.position
              retarget(d)
              if (!change.pressed) drop(d)
            }
            if (!change.pressed) break
          }
        }
      }
      .then(
        if (drawer == null) Modifier
        else Modifier.drawerPull(
          drawer,
          settings.drawer.pullSlopDp.toFloat(),
          enabled = { !latestEditing && drag == null && menus?.current == null },
          startsAt = { at ->
            when {
              pagerState.isScrollInProgress -> false
              pagerState.currentPage >= 1 -> true
              // On Today the swipe starts below the Ask tray, and only once its own content has nothing more to scroll.
              else -> at.y + host.rootPos.y > host.askBottom && !todayScroll.canScrollForward
            }
          },
        ),
      ),
  ) {
    HorizontalPager(
      state = pagerState,
      modifier = Modifier.fillMaxSize(),
      userScrollEnabled = drag == null,
      key = { if (it == 0) "today" else "page-$it" },
    ) { page ->
      if (page == 0) {
        TodayPage(wipe, todayScroll, onAsk, onScenarios, onConversations, onAgents, onServer, dayCard, dayCardPlace, onAskPlaced = { host.askBottom = it }, onLongPress = { actions.onSelect(null); actions.onEditing(true) })
      } else {
        AppPage(
          index = page,
          apps = appPages.getOrElse(page - 1) { emptyList() },
          env = env,
          host = host,
          wipe = wipe,
          editing = editing,
          selected = selected,
          dragId = drag?.takeIf { !it.armed }?.app?.packageName,
          wobble = wobble,
          onLongPress = { app, anchor ->
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            actions.onSelect(null)
            if (latestEditing) {
              drag = Drag(app).also { it.pointer = host.last }
            } else {
              // Outside editing a held icon opens its menu; the finger moving away from it starts moving the icon instead.
              actions.onMenu(app, anchor)
              drag = Drag(app).also { it.armed = true; it.start = host.last; it.pointer = host.last }
            }
          },
          onEnterEdit = { actions.onSelect(null); actions.onEditing(true) },
          onWidgetHeld = { id ->
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            actions.onEditing(true)
            actions.onSelect(id)
          },
        )
      }
    }
    if (settings.pageDots && pageCount > 1) {
      PageDots(pagerState, Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp).wiped(wipe))
    }
    if (editing) {
      EditBar(
        selectedWidget = selected?.let { id -> layout.widgets().firstOrNull { it.id == id } },
        addable = minis.filter { miniHomeId(it.id) !in layout.placed() },
        widgetOffers = widgetOffers,
        actions = actions,
        modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 8.dp),
      )
    }
    // The icon being moved follows the finger above everything.
    drag?.takeIf { !it.armed }?.let { d ->
      val half = with(density) { (settings.iconSizeDp.dp / 2).toPx() }
      Box(Modifier.offset { IntOffset((d.pointer.x - half).roundToInt(), (d.pointer.y - half).roundToInt()) }.graphicsLayer { scaleX = 1.12f; scaleY = 1.12f }) {
        AppIconImage(d.app, Modifier, settings.iconSizeDp.dp)
      }
    }
  }
}

/** An icon being moved: what it is, where the finger is (from the top left of the home) and which place of which page it would take. */
private class Drag(val app: AppEntry) {
  /** Held but not moved yet, with the menu open: it becomes a move once the finger leaves the icon. */
  var armed by mutableStateOf(false)
  var start = Offset.Zero
  var pointer by mutableStateOf(Offset.Zero)
  var page by mutableIntStateOf(-1)
  var index by mutableIntStateOf(0)
  var dropped by mutableStateOf(false)
}

/** What the drag needs to know about where things are on screen, which is not state anything draws from. */
private class DragHost {
  var rootPos = Offset.Zero
  var rootWidth = 0f
  var last = Offset.Zero
  /** The bottom of Today's Ask tray, in the root's coordinates: a swipe up below it pulls the drawer. */
  var askBottom = Float.MAX_VALUE
  val bounds = HashMap<Int, GridBounds>()
}

private class GridBounds(val origin: Offset, val width: Float, val rowPx: Float)

@Stable
private class PageEnv(val settings: HomeSettings, val actions: HomeActions)

internal fun Modifier.wiped(wipe: ScreenWipe): Modifier = graphicsLayer { alpha = homeAlpha(wipe.fraction.value) }

@Composable
private fun TodayPage(
  wipe: ScreenWipe,
  scroll: ScrollState,
  onAsk: () -> Unit,
  onScenarios: () -> Unit,
  onConversations: () -> Unit,
  onAgents: () -> Unit,
  onServer: () -> Unit,
  dayCard: (@Composable (Modifier) -> Unit)?,
  dayCardPlace: DayCardPlace,
  onAskPlaced: (Float) -> Unit,
  onLongPress: () -> Unit,
) {
  Column(
    Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onLongPress = { onLongPress() }) }.verticalScroll(scroll).padding(horizontal = 24.dp),
    verticalArrangement = Arrangement.spacedBy(20.dp),
  ) {
    Greeting(Modifier.padding(top = 24.dp).wiped(wipe))
    // The day card is asked for apart from everything else here: the bar and the links do not wait for it.
    if (dayCardPlace == DayCardPlace.UnderGreeting) dayCard?.invoke(Modifier.wiped(wipe))
    // The conversation grows out of this box and folds back into it.
    AskTray(Modifier.sharedAskBar().askBarOrigin(26.dp).onGloballyPositioned { onAskPlaced(it.boundsInRoot().bottom) }, onClick = onAsk)
    if (dayCardPlace == DayCardPlace.UnderAsk) dayCard?.invoke(Modifier.wiped(wipe))
    // The scenarios of the contract can be walked through from here.
    FlowRow(Modifier.wiped(wipe), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
      Text(stringResource(R.string.conversations), Modifier.clickable(onClick = onConversations).padding(vertical = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(stringResource(R.string.agents_and_apps), Modifier.clickable(onClick = onAgents).padding(vertical = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(stringResource(R.string.scenarios), Modifier.clickable(onClick = onScenarios).padding(vertical = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(stringResource(R.string.pair_link), Modifier.clickable(onClick = onServer).padding(vertical = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/**
 * One page of apps: a fixed grid of places, each icon laid at its own place and moving to a new one when the order changes,
 * so the others step aside for the one being moved. There are never more icons than places, so nothing here scrolls.
 */
@Composable
private fun AppPage(
  index: Int,
  apps: List<PageThing>,
  env: PageEnv,
  host: DragHost,
  wipe: ScreenWipe,
  editing: Boolean,
  selected: String?,
  dragId: String?,
  wobble: State<Float>?,
  onLongPress: (AppEntry, Rect) -> Unit,
  onEnterEdit: () -> Unit,
  onWidgetHeld: (String) -> Unit,
) {
  val settings = env.settings
  val cols = settings.appColumns.coerceAtLeast(1)
  val rows = settings.pageRows.coerceAtLeast(1)
  val density = LocalDensity.current
  BoxWithConstraints(
    Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 64.dp, bottom = 28.dp).wiped(wipe)
      // Touching and holding empty space edits the home; a tap on it lets go of the chosen icon.
      .pointerInput(editing) { detectTapGestures(onLongPress = { onEnterEdit() }, onTap = { if (editing) env.actions.onSelect(null) }) },
  ) {
    val cellW = maxWidth / cols
    val rowH = minOf(maxHeight / rows, settings.rowHeightDp.dp)
    val rowPx = with(density) { rowH.toPx() }
    // Where the places are, for the drag to know which one the finger is over.
    Box(Modifier.fillMaxSize().onGloballyPositioned { host.bounds[index] = GridBounds(it.positionInRoot(), it.size.width.toFloat(), rowPx) })
    // Apps take one place each and a widget its span, laid in order (see pack).
    val cells = remember(apps, cols, rows) { pack(apps.map { it.item }, cols, rows) }
    apps.forEachIndexed { i, thing ->
      val cell = cells.getOrNull(i) ?: return@forEachIndexed
      key(thing.id) {
        when (thing) {
          is PageThing.Icon -> AppCell(thing.app, cell, cellW, rowH, env, editing, dragId == thing.id, wobble, onLongPress)
          is PageThing.Hosted -> HostedWidgetCell(thing.widget, cell, cellW, rowH, editing, selected == thing.id, env.settings.reflowMillis, onSelect = { env.actions.onSelect(thing.id) }, onHeld = { onWidgetHeld(thing.id) })
        }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppCell(
  app: AppEntry,
  cell: Cell,
  cellW: Dp,
  rowH: Dp,
  env: PageEnv,
  editing: Boolean,
  dragged: Boolean,
  wobble: State<Float>?,
  onLongPress: (AppEntry, Rect) -> Unit,
) {
  val settings = env.settings
  val motion = LocalMotion.current
  val density = LocalDensity.current
  val target = with(density) { IntOffset((cellW * cell.col).roundToPx(), (rowH * cell.row).roundToPx()) }
  val offset by animateIntOffsetAsState(target, motion.tweenOrSnap(settings.reflowMillis, easing = MedraEase), label = "slot")
  val seed = remember(app.packageName) { wobbleSeed(app.packageName) }
  val tone = MaterialTheme.colorScheme.onSurface
  // While editing every icon sits on a calm tone, so the home reads as something that can be changed.
  val toneAlpha by animateFloatAsState(if (editing) settings.editToneAlpha else 0f, motion.tweenOrSnap(motion.pressMillis, easing = MedraEase), label = "edit tone")
  val earlier = stringResource(R.string.move_earlier)
  val later = stringResource(R.string.move_later)
  val remove = stringResource(R.string.remove_from_home)
  val opens = stringResource(R.string.open_app, app.label)
  val menuLabel = stringResource(R.string.app_menu, app.label)
  val removeLabel = stringResource(R.string.remove_app_from_home, app.label)
  // Where the icon is, for its menu to open at it. Not state: nothing is drawn from it.
  val box = remember { RectBox() }
  // A Medra app's page grows out of its icon.
  val origin = app.mini?.let { Modifier.opensFrom(appOriginKey(it.app), 20.dp) } ?: Modifier
  Box(
    Modifier.offset { offset }.size(cellW, rowH).padding(horizontal = 2.dp).then(origin)
      .semantics(mergeDescendants = true) {
        if (editing) customActions = listOf(
          CustomAccessibilityAction(earlier) { env.actions.onShift(app.packageName, -1); true },
          CustomAccessibilityAction(later) { env.actions.onShift(app.packageName, 1); true },
          CustomAccessibilityAction(remove) { env.actions.onRemove(app.packageName); true },
        )
      },
    contentAlignment = Alignment.TopCenter,
  ) {
    if (dragged) {
      Box(Modifier.padding(top = 2.dp).size(settings.iconSizeDp.dp + 16.dp).background(tone.copy(alpha = 0.08f), RoundedCornerShape(20.dp)))
    } else {
      Column(
        Modifier.fillMaxSize().graphicsLayer {
          val phase = wobble?.value
          rotationZ = if (phase != null) wobbleAngle(phase, seed, settings.wobbleDegrees) else 0f
        }
          .drawBehind { if (toneAlpha > 0f) drawRoundRect(tone.copy(alpha = toneAlpha), cornerRadius = CornerRadius(20.dp.toPx())) }
          .onGloballyPositioned { box.rect = it.boundsInRoot() }
          .combinedClickable(
            onClickLabel = if (editing) menuLabel else opens,
            onClick = { if (editing) env.actions.onMenu(app, box.rect) else env.actions.onOpen(app) },
            onLongClickLabel = menuLabel,
            onLongClick = { onLongPress(app, box.rect) },
          )
          .padding(top = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        AppIconImage(app, Modifier, settings.iconSizeDp.dp)
        // A long name fades at its end instead of ending in dots.
        FadingText(app.label, Modifier.padding(top = 6.dp), MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
      }
      if (editing) {
        // Its centre sits on the icon's top left corner.
        RemoveBadge(removeLabel, Modifier.offset(x = -(settings.iconSizeDp.dp / 2) + 2.dp, y = (-14).dp)) { env.actions.onRemove(app.packageName) }
      }
    }
  }
}

/** A box on screen kept for later, outside of composition state. */
internal class RectBox {
  var rect = Rect.Zero
}

/** The small "-" on an icon while editing: it takes the app off the home (it stays installed, and in the drawer). */
@Composable
private fun RemoveBadge(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Box(modifier.size(44.dp).clip(CircleShape).pressTone(CircleShape, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
    Box(
      Modifier.size(22.dp).background(colors.surfaceContainerHighest, CircleShape).border(1.dp, colors.outlineVariant, CircleShape),
      contentAlignment = Alignment.Center,
    ) { lucide("minus")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onSurface) } }
  }
}

/** The dots under the pages: one for each, the one the person is on strongest. */
@Composable
private fun PageDots(state: PagerState, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val label = stringResource(R.string.page_of, state.currentPage + 1, state.pageCount)
  Row(modifier.clearAndSetSemantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    repeat(state.pageCount) { i ->
      val on by animateFloatAsState(if (i == state.currentPage) 1f else 0f, tweenSoft(), label = "dot")
      Box(Modifier.size(6.dp).graphicsLayer { alpha = 0.28f + 0.62f * on; scaleX = 1f + 0.35f * on; scaleY = 1f + 0.35f * on }.background(colors.onSurfaceVariant, CircleShape))
    }
  }
}

@Composable
private fun tweenSoft() = LocalMotion.current.tweenOrSnap<Float>(LocalMotion.current.pressMillis * 2, easing = MedraEase)

/**
 * The top of the home while it is edited: what to do (or, with a widget chosen, what can be done to it), the + that puts a
 * Medra app or a widget on the home, and Done.
 */
@Composable
private fun EditBar(
  selectedWidget: HomeItem.Widget?,
  addable: List<MedraApp>,
  widgetOffers: List<WidgetOffer>,
  actions: HomeActions,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  Row(
    modifier.fillMaxWidth().semantics { isTraversalGroup = true; traversalIndex = -1f },
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    if (selectedWidget != null) {
      // A widget is not moved by hand yet: it steps earlier or later in the order, and comes off the home.
      val id = selectedWidget.id
      Row(Modifier.weight(1f).background(colors.surfaceVariant, RoundedCornerShape(26.dp)).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BarIcon("circle-minus", stringResource(R.string.remove_from_home)) { actions.onRemove(id) }
        BarIcon("arrow-left", stringResource(R.string.move_earlier)) { actions.onShift(id, -1) }
        BarIcon("arrow-right", stringResource(R.string.move_later)) { actions.onShift(id, 1) }
      }
    } else {
      Text(stringResource(R.string.edit_hint), Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
      // The Medra apps that are not on the home yet, and the widgets, can be put there from here, like an app from the drawer.
      val items = addable.map { app -> MenuItem(app.name, app.icon) { actions.onAddMini(app) } } + widgetOffers.map { offer -> MenuItem(offer.label, offer.icon) { offer.onPick() } }
      if (items.isNotEmpty()) {
        val add = stringResource(R.string.add_to_home_menu)
        PopoverMenu(label = add, items = items, width = 280.dp) {
          Box(Modifier.size(48.dp).background(colors.surfaceVariant, CircleShape).semantics { contentDescription = add }, contentAlignment = Alignment.Center) {
            lucide("plus")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurface) }
          }
        }
      }
    }
    val done = stringResource(R.string.done)
    // The fill tone: the strongest tone on the screen, for the one way out.
    Row(
      Modifier.heightIn(min = 48.dp).background(colors.onSurface, RoundedCornerShape(26.dp)).pressTone(RoundedCornerShape(26.dp)) { actions.onEditing(false) }.padding(horizontal = 18.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      lucide("check")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.surface) }
      Text(done, style = MaterialTheme.typography.labelLarge, color = colors.surface)
    }
  }
}

/** An icon button of the edit bar: a 48 dp target, a name for those who cannot see it, and the long-press label. */
@Composable
private fun BarIcon(icon: String, label: String, onClick: () -> Unit) {
  Hint(label) {
    Box(Modifier.size(48.dp).pressTone(CircleShape, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
      lucide(icon)?.let { Icon(it, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface) }
    }
  }
}

/** The icons already drawn, so a quick scroll through the drawer does not read them from the system again. */
private object AppIcons {
  val cache = LruCache<String, ImageBitmap>(160)
}

private fun Context.loadIcon(pkg: String): ImageBitmap? {
  val drawable: Drawable = runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull() ?: return null
  return runCatching { drawable.toBitmap().asImageBitmap() }.getOrNull()?.also { AppIcons.cache.put(pkg, it) }
}

/** The launcher icon of an app. It is read off the main thread the first time and kept after, so scrolling never waits for it. */
@Composable
internal fun AppIconImage(app: AppEntry, modifier: Modifier = Modifier, size: Dp = 52.dp) {
  val mini = app.mini
  if (mini != null) {
    MiniAppIcon(mini.icon, size, modifier, paused = mini.paused)
    return
  }
  val context = LocalContext.current.applicationContext
  // The icon belongs to the package it was read for: a slot that is given another app (the dock after one leaves) must not keep
  // the old app's picture while the new one is read, so the state is made again for each package.
  val icon = remember(app.packageName) { mutableStateOf(AppIcons.cache.get(app.packageName)) }
  LaunchedEffect(app.packageName) {
    if (icon.value == null) icon.value = withContext(Dispatchers.Default) { context.loadIcon(app.packageName) }
  }
  Box(modifier.size(size)) {
    icon.value?.let { Image(bitmap = it, contentDescription = null, modifier = Modifier.size(size)) }
  }
}

internal fun Context.open(app: AppEntry) {
  packageManager.getLaunchIntentForPackage(app.packageName)?.let { startActivity(it) }
}

/** The system's page about the app, where it can be stopped, cleared or its permissions changed. */
internal fun Context.showInfo(app: AppEntry) {
  runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/**
 * What asks the system to uninstall the app, which asks the person once more and answers with how it went. It needs
 * REQUEST_DELETE_PACKAGES in the manifest: without it the system's uninstaller closes at once and does nothing.
 */
@Suppress("DEPRECATION") // ACTION_UNINSTALL_PACKAGE is the one that answers; PackageInstaller.uninstall needs a receiver for the same.
internal fun uninstallIntent(app: AppEntry): Intent =
  Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:${app.packageName}")).putExtra(Intent.EXTRA_RETURN_RESULT, true)

/** Whether a package is still on the phone, after the uninstaller has answered. */
internal fun Context.isInstalled(pkg: String): Boolean = runCatching { packageManager.getPackageInfo(pkg, 0) }.isSuccess

/** How much of the home's own content shows when [shown] of it is (1 whole): it never goes, it only dims to [floor] while a screen covers it. */
internal fun homeAlpha(shown: Float, floor: Float = 0.55f): Float = floor + (1f - floor) * shown.coerceIn(0f, 1f)
