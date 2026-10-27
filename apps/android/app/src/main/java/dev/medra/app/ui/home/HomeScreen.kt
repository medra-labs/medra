package dev.medra.app.ui.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.AppEntry
import dev.medra.app.data.MedraApp
import dev.medra.app.settings.HomeSettings
import dev.medra.app.ui.apps.appOriginKey
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.motion.HeldMenu
import dev.medra.app.ui.motion.LocalHeldMenus
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.MenuItem
import dev.medra.app.ui.motion.ScreenWipe
import dev.medra.app.ui.motion.opensFrom
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.rememberScreenWipe
import dev.medra.app.ui.motion.tweenOrSnap
import dev.medra.app.ui.render.lucide
import java.time.LocalDateTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlin.math.roundToInt

/** What the home asks the person's choices to do, so the screen holds none of the layout itself. */
@Stable
class HomeActions(
  val onOpen: (AppEntry) -> Unit,
  val onEditing: (Boolean) -> Unit,
  val onSelect: (String?) -> Unit,
  val onMoveTo: (id: String, page: Int, row: Int, col: Int) -> Unit,
  val onNudge: (id: String, dRow: Int, dCol: Int) -> Unit,
  val onResize: (id: String, columns: Int, rows: Int) -> Unit,
  val onMerge: (dragged: String, onto: String) -> Unit,
  val onRemove: (String) -> Unit,
  val onTakeOutOfFolder: (folder: String, app: String) -> Unit,
  val onTakeOutOfStack: (stack: String, widget: String) -> Unit,
  val onShowInStack: (stack: String, index: Int) -> Unit,
  val onRotate: (stack: String, on: Boolean) -> Unit,
  val onRenameFolder: (folder: String, name: String) -> Unit,
  val onAddBlock: (BlockKind, page: Int) -> Unit,
  val onAddMini: (MedraApp, page: Int) -> Unit,
  val onAddApp: (String, page: Int) -> Unit,
  /** The Add sheet opened on [page]: a widget picked there goes to that page first. */
  val onAddingOn: (page: Int) -> Unit,
  val onLook: (HomeLook) -> Unit,
  /** A look that only shows while a slider moves; [onLook] keeps the last one. */
  val onLookPreview: (HomeLook) -> Unit = onLook,
  val onPickPhoto: () -> Unit,
  val onSettings: () -> Unit,
  /** Holds the app's own menu open at its icon (open, dock, app info, uninstall), whose box on screen is given. */
  val onAppMenu: (AppEntry, Rect) -> Unit,
  /** Asks the phone's launcher to pin one of Medra's widgets too; null when it cannot (Medra is that launcher). */
  val onPinToLauncher: ((HomeItem.Widget) -> Unit)? = null,
  val blocks: BlockActions = BlockActions(),
)

/**
 * The home: pages of a free grid you swipe through, with dots under them. Anything sits at any cell (apps, folders, widgets,
 * stacks of widgets and Medra's own blocks), empty cells stay empty, and everything can be moved, resized, taken off and put
 * back. The dock belongs to the navigation, which folds it; the drawer comes up from the bottom.
 */
@Composable
fun HomeScreen(
  model: HomeModel,
  editing: Boolean,
  selected: String?,
  settings: HomeSettings,
  actions: HomeActions,
  revealPage: Flow<Int>,
  wobble: State<Float>?,
  modifier: Modifier = Modifier,
  feed: HomeFeed = HomeFeed(),
  dayCard: (@Composable (Modifier, PhotoGlass) -> Unit)? = null,
  /** The Medra apps the person has, for the Add sheet to offer the ones that are not on the home. */
  minis: List<MedraApp> = emptyList(),
  /** Every installed app, for the Add sheet. */
  installed: List<AppEntry> = emptyList(),
  /** The widgets the Add sheet offers: Medra's own first, then a way to the other apps' widgets. */
  widgetOffers: List<WidgetOffer> = emptyList(),
  /** The drawer, which a swipe up on the pages pulls up with the finger. */
  drawer: DrawerSheetState? = null,
  /** Fires when Customize should open (asked from Medra's settings). */
  customizeRequests: Flow<Unit> = kotlinx.coroutines.flow.emptyFlow(),
) {
  val layout = model.layout
  val look = layout.look
  val cols = layout.columns.coerceAtLeast(1)
  val rows = layout.rows.coerceAtLeast(1)
  val density = LocalDensity.current
  val haptic = LocalHapticFeedback.current
  val menus = LocalHeldMenus.current
  val motion = LocalMotion.current
  val wipe = rememberScreenWipe()
  val slopPx = with(density) { settings.drawer.pullSlopDp.dp.toPx() }
  val iconSize = (if (look.largeIcons) settings.largeIconSizeDp else settings.iconSizeDp).dp
  val labels = look.labels && !look.largeIcons
  // What belongs to an optional feature the server lists as off is left out (features/Features.kt).
  val features by dev.medra.app.features.Features.states.collectAsState()

  var drag by remember { mutableStateOf<Drag?>(null) }
  var adding by remember { mutableStateOf(false) }
  var customizing by remember { mutableStateOf(false) }
  // Customize shows the home at rest, so editing pauses while it is open and comes back when it closes.
  var resumeEditing by remember { mutableStateOf(false) }
  var customizeTab by rememberSaveable { mutableStateOf(CustomizeTab.Wallpaper) }
  var openFolder by remember { mutableStateOf<String?>(null) }
  val latestLayout by rememberUpdatedState(layout)
  val latestEditing by rememberUpdatedState(editing)
  val host = remember { GridHost() }
  val hour = rememberHour()

  // While editing there is always one empty page after the last, to drop something on to start a new one.
  val pageCount = (layout.pages.size + if (editing) 1 else 0).coerceAtLeast(1)
  val count by rememberUpdatedState(pageCount)
  val pagerState = rememberPagerState { count }

  // What the pages show: during a drag, what is in the way has already stepped aside for the one being moved.
  val shown by remember(layout) {
    derivedStateOf {
      val d = drag
      // Over something it could join, nothing steps aside: the wait there decides between joining it and moving on.
      if (d == null || d.armed || d.page < 0 || d.merge != null) layout
      else layout.moveTo(d.id, d.page, d.row, d.col, keepEmpty = true).let { if (it == layout) layout else it }
    }
  }

  fun retarget(d: Drag) {
    val page = pagerState.currentPage
    if (pagerState.isScrollInProgress) return
    val b = host.grids[page] ?: return
    val local = d.pointer + host.rootPos - b.origin
    d.page = page
    val (r, c) = dropCell(local.x, local.y, d.grab.x, d.grab.y, b.cellW, b.cellH, d.width, d.height, cols, rows)
    d.row = r
    d.col = c
    // Over another icon (its middle) or another widget, the drop puts them together once the finger has waited there.
    val under = cellAt(local.x, local.y, b.cellW * cols, b.cellH * rows, cols, rows)
    val onto = latestLayout.pages.getOrNull(page)?.items?.firstOrNull { it.id != d.id && it.covers(under.first, under.second) }
    val middle = onto != null && run {
      val cx = (local.x - onto.col * b.cellW) / (onto.width * b.cellW)
      val cy = (local.y - onto.row * b.cellH) / (onto.height * b.cellH)
      !onto.item.isIcon || (cx in 0.2f..0.8f && cy in 0.1f..0.75f)
    }
    val candidate = onto?.takeIf { middle && canMerge(d.item, it.item) }?.id
    if (candidate != d.merge) {
      d.merge = candidate
      d.mergeSince = System.nanoTime() / 1_000_000
      d.mergeArmed = false
    }
  }

  fun drop(d: Drag) {
    d.dropped = true
    val target = d.merge
    when {
      target != null && d.mergeArmed -> actions.onMerge(d.id, target)
      d.page >= 0 && latestLayout.moveTo(d.id, d.page, d.row, d.col) != latestLayout -> actions.onMoveTo(d.id, d.page, d.row, d.col)
      else -> drag = null
    }
  }

  fun startDrag(p: Placed, rect: Rect, armed: Boolean) {
    drag = Drag(p.id, p.item, p.width, p.height, grab = host.last + host.rootPos - rect.topLeft).also {
      it.armed = armed
      it.start = host.last
      it.pointer = host.last
      it.size = rect.size
    }
  }

  val itemMenu = rememberItemMenu(settings, actions, onOpenFolder = { openFolder = it })
  val emptyLabels = EmptyMenuLabels.of()

  /** An item was held: outside editing its menu opens and moving away starts the edit and the move; editing, it is picked up. */
  fun held(p: Placed, rect: Rect) {
    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    if (latestEditing) { startDrag(p, rect, armed = false); return }
    val entry = model.entries[p.id]
    if (entry != null) actions.onAppMenu(entry, rect) else itemMenu(p, rect, model.entries)
    startDrag(p, rect, armed = true)
  }

  fun openCustomize() {
    resumeEditing = latestEditing
    if (latestEditing) actions.onEditing(false)
    customizing = true
  }

  fun closeCustomize(resume: Boolean = true) {
    if (!customizing) return
    customizing = false
    if (resume && resumeEditing) actions.onEditing(true)
    resumeEditing = false
  }

  LaunchedEffect(layout) { drag?.let { if (it.dropped) drag = null } }
  LaunchedEffect(Unit) { customizeRequests.collect { openCustomize() } }
  LaunchedEffect(Unit) {
    revealPage.collect {
      // Home goes back to the first page and closes whatever is open, Customize too.
      closeCustomize(resume = false)
      pagerState.animateScrollToPage(it.coerceIn(0, pagerState.pageCount - 1))
    }
  }
  LaunchedEffect(pagerState.settledPage) { drag?.let { if (!it.dropped && !it.armed) retarget(it) } }
  // A drag held at the edge of the screen turns the page once it has waited there; one held over another item merges after a wait.
  val holding = drag != null
  LaunchedEffect(holding) {
    if (!holding) return@LaunchedEffect
    val dwell = EdgeDwell(settings.edgeDwellMillis.toLong())
    val zone = with(density) { settings.edgeZoneDp.dp.toPx() }
    while (true) {
      delay(40)
      val d = drag ?: break
      if (d.dropped) break
      if (d.armed) continue
      val now = System.nanoTime() / 1_000_000
      if (d.merge != null && !d.mergeArmed && now - d.mergeSince >= settings.mergeHoverMillis) { d.mergeArmed = true; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
      val turn = dwell.step(edgeOf(d.pointer.x, host.rootWidth, zone), now) ?: continue
      val to = pagerState.currentPage + if (turn == Edge.Left) -1 else 1
      // Past the last page there is one page to start a new one on, and no more: turning does not make pages forever.
      if (to in 0..minOf(latestLayout.pages.size, pagerState.pageCount - 1) && !pagerState.isScrollInProgress) pagerState.animateScrollToPage(to)
    }
  }
  BackHandler(enabled = editing && !adding && !customizing && openFolder == null) { actions.onEditing(false) }
  BackHandler(enabled = customizing) { closeCustomize() }

  Box(
    modifier.fillMaxSize()
      .onGloballyPositioned { host.rootPos = it.positionInRoot(); host.rootWidth = it.size.width.toFloat() }
      .pointerInput(Unit) {
        // The drag is followed here, above the pages, because an item changes pages (and so leaves the composition it was
        // pressed in) while the finger is still down. It looks first and takes the moves only once something was picked up.
        awaitEachGesture {
          val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
          host.last = down.position
          // Editing, a finger that moves off an item picks it up straight away, as on iOS; a handle is left to resize.
          val rootDown = down.position + host.rootPos
          val pickable = if (latestEditing && drag == null && host.handles.values.none { it.contains(rootDown) }) host.itemAt(rootDown, pagerState.currentPage) else null
          while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            host.last = change.position
            val d = drag
            if (d == null && pickable != null && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
              val p = latestLayout.find(pickable.first)
              if (p != null) {
                startDrag(p, pickable.second, armed = false)
                drag?.let { it.pointer = change.position; retarget(it) }
                change.consume()
              }
            } else if (d != null && d.armed) {
              // Held without editing: the menu is open at the item. Letting go keeps it; moving away starts the edit and the move.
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
          enabled = { !latestEditing && drag == null && menus?.current == null && openFolder == null && !adding && !customizing },
          // A swipe up on a stack changes its widget, and the day card scrolls: the drawer starts anywhere else.
          startsAt = { at -> !pagerState.isScrollInProgress && host.scrollers.values.none { it.contains(at + host.rootPos) } },
        ),
      ),
  ) {
    Column(Modifier.fillMaxSize()) {
      // The top strip: the edit mode's bar, and nothing at rest so the grid never moves when editing starts.
      Box(Modifier.fillMaxWidth().height(settings.editBarDp.dp)) {
        if (editing) {
          EditBar(
            onAdd = { adding = true; actions.onAddingOn(pagerState.currentPage) },
            onCustomize = ::openCustomize,
            onDone = { actions.onEditing(false) },
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 16.dp),
          )
        }
      }
      HorizontalPager(
        state = pagerState,
        // While Customize is open the home is a picture of the choices, not something to open: TalkBack stays in the panel.
        modifier = Modifier.weight(1f).fillMaxWidth().then(if (customizing) Modifier.clearAndSetSemantics {} else Modifier),
        userScrollEnabled = drag == null || drag?.armed == true,
        key = { "page-$it" },
      ) { page ->
        GridPage(
          index = page,
          page = shown.pages.getOrNull(page) ?: HomePage(),
          columns = cols,
          rows = rows,
          env = PageEnv(settings, actions, model.entries, dev.medra.app.features.feedShown(feed, features), minis = minis, look = look, iconSize = iconSize, labels = labels, hour = hour, dayCard = dayCard.takeIf { dev.medra.app.features.pieceOn(dev.medra.app.features.PhonePiece.DayCard, features) }),
          host = host,
          wipe = wipe,
          editing = editing,
          selected = selected,
          drag = drag,
          wobble = wobble,
          onHeld = ::held,
          onOpenFolder = { openFolder = it },
          onEmptyHeld = { at ->
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            menus?.show(emptyMenu(at, editing, onEdit = { actions.onSelect(null); actions.onEditing(true) }, onAdd = { actions.onEditing(true); adding = true; actions.onAddingOn(page) }, onCustomize = ::openCustomize, onSettings = actions.onSettings, labels = emptyLabels))
          },
        )
      }
      Box(Modifier.fillMaxWidth().height(24.dp), contentAlignment = Alignment.Center) {
        // Over a photo the dots sit on a small glass, or the quiet ones would be lost in it.
        val glass = settings.photoGlass(look)
        val dotsGlass = if (glass.shows) Modifier.photoGlass(glass, corner = 12.dp).padding(horizontal = 10.dp, vertical = 5.dp) else Modifier
        if (settings.pageDots && pageCount > 1) PageDots(pagerState, Modifier.wiped(wipe).then(dotsGlass))
      }
    }
    // The item being moved follows the finger above everything.
    drag?.takeIf { !it.armed && !it.dropped }?.let { d ->
      DragGhost(d, model.entries, look, iconSize, labels)
    }
    AddSheet(
      visible = adding,
      blocks = BlockKind.entries.filter { it !in layout.blocks() },
      widgetOffers = widgetOffers.map { o -> WidgetOffer(o.key, o.label, o.icon) { adding = false; o.onPick() } },
      minis = minis.filter { miniHomeId(it.id) !in layout.placed() },
      apps = installed.filter { it.packageName !in layout.placed() },
      look = look,
      onBlock = { adding = false; actions.onAddBlock(it, pagerState.currentPage) },
      onMini = { adding = false; actions.onAddMini(it, pagerState.currentPage) },
      onApp = { adding = false; actions.onAddApp(it.packageName, pagerState.currentPage) },
      onDismiss = { adding = false },
    )
    if (customizing) {
      // Over the home and under the panel: a tap on the home closes Customize, and a swipe still turns its pages, so each
      // page can be seen with the new look. Nothing on the home opens from here.
      val scope = rememberCoroutineScope()
      Box(
        Modifier.fillMaxSize().clearAndSetSemantics {}
          .pointerInput(Unit) { detectTapGestures(onTap = { closeCustomize() }) }
          .draggable(
            rememberDraggableState { pagerState.dispatchRawDelta(-it) },
            Orientation.Horizontal,
            onDragStopped = { velocity ->
              val target = when {
                velocity < -600f -> pagerState.currentPage + 1
                velocity > 600f -> pagerState.currentPage - 1
                else -> pagerState.currentPage
              }.coerceIn(0, pagerState.pageCount - 1)
              scope.launch { pagerState.animateScrollToPage(target) }
            },
          ),
      )
    }
    CustomizePanel(
      visible = customizing,
      look = look,
      settings = settings,
      samples = remember(model) { iconSamples(model) },
      minis = remember(model) { miniSamples(model) },
      tab = customizeTab,
      onTab = { customizeTab = it },
      onLook = actions.onLook,
      onLookPreview = actions.onLookPreview,
      onPickPhoto = actions.onPickPhoto,
      onSettings = { closeCustomize(resume = false); actions.onSettings() },
      onDismiss = { closeCustomize() },
      modifier = Modifier.align(Alignment.BottomCenter),
    )
    FolderPanel(
      folder = openFolder?.let { id -> layout.find(id)?.item as? HomeItem.Folder },
      entries = model.entries,
      look = look,
      iconSize = iconSize,
      onOpen = { openFolder = null; actions.onOpen(it) },
      onRename = { name -> openFolder?.let { actions.onRenameFolder(it, name) } },
      onTakeOut = { app -> openFolder?.let { actions.onTakeOutOfFolder(it, app) } },
      onRemove = { app -> actions.onRemove(app) },
      onDismiss = { openFolder = null },
    )
  }
}

/** The hour now, which moves on while the home is open: stacks that rotate follow it. */
@Composable
private fun rememberHour(): Int {
  var hour by remember { mutableIntStateOf(LocalDateTime.now().hour) }
  LaunchedEffect(Unit) {
    while (true) {
      delay(millisToNextHour(LocalDateTime.now()))
      hour = LocalDateTime.now().hour
    }
  }
  return hour
}

/** Something being moved: what it is, where the finger is (from the top left of the home), and where it would land. */
private class Drag(val id: String, val item: HomeItem, val width: Int, val height: Int, val grab: Offset) {
  /** Held but not moved yet, with the menu open: it becomes a move once the finger leaves the item. */
  var armed by mutableStateOf(false)
  var start = Offset.Zero
  var size = Size.Zero
  var pointer by mutableStateOf(Offset.Zero)
  var page by mutableIntStateOf(-1)
  var row by mutableIntStateOf(0)
  var col by mutableIntStateOf(0)
  /** The item it is over, which it would make a folder or a stack with, and since when. */
  var merge by mutableStateOf<String?>(null)
  var mergeSince by mutableLongStateOf(0L)
  var mergeArmed by mutableStateOf(false)
  var dropped by mutableStateOf(false)
}

/** Where things are on screen, for the gestures; not state anything draws from. */
private class GridHost {
  var rootPos = Offset.Zero
  var rootWidth = 0f
  var last = Offset.Zero
  val grids = HashMap<Int, GridBounds>()
  /** Each item's box in the root's coordinates, with its page. */
  val items = HashMap<String, Pair<Int, Rect>>()
  /** The boxes of the resize handles, which the drag leaves alone. */
  val handles = HashMap<String, Rect>()
  /** The boxes where a vertical swipe belongs to the item (a stack, the day card), not to the drawer. */
  val scrollers = HashMap<String, Rect>()

  fun itemAt(at: Offset, page: Int): Pair<String, Rect>? = items.entries.firstOrNull { it.value.first == page && it.value.second.contains(at) }?.let { it.key to it.value.second }
}

private class GridBounds(val origin: Offset, val cellW: Float, val cellH: Float)

/** What every cell of a page needs, in one place. */
@Stable
private class PageEnv(
  val settings: HomeSettings,
  val actions: HomeActions,
  val entries: Map<String, AppEntry>,
  val feed: HomeFeed,
  val minis: List<MedraApp>,
  val look: HomeLook,
  val iconSize: Dp,
  val labels: Boolean,
  val hour: Int,
  val dayCard: (@Composable (Modifier, PhotoGlass) -> Unit)?,
)

internal fun Modifier.wiped(wipe: ScreenWipe): Modifier = graphicsLayer { alpha = homeAlpha(wipe.fraction.value) }

/** One page: a grid of cells where each item sits at its own place and slides to a new one when it moves. */
@Composable
private fun GridPage(
  index: Int,
  page: HomePage,
  columns: Int,
  rows: Int,
  env: PageEnv,
  host: GridHost,
  wipe: ScreenWipe,
  editing: Boolean,
  selected: String?,
  drag: Drag?,
  wobble: State<Float>?,
  onHeld: (Placed, Rect) -> Unit,
  onOpenFolder: (String) -> Unit,
  onEmptyHeld: (Rect) -> Unit,
) {
  val settings = env.settings
  val density = LocalDensity.current
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val pageLabel = stringResource(R.string.home_page, index + 1)
  BoxWithConstraints(
    Modifier.fillMaxSize().padding(horizontal = 12.dp).wiped(wipe).semantics { contentDescription = pageLabel }
      // Touching and holding empty space opens the home's menu; a tap on it lets go of the chosen widget.
      .pointerInput(editing) {
        detectTapGestures(
          // Only over a free cell: an item held has its own menu (its own hold watch sees the touch too, and does not take it).
          onLongPress = { at ->
            val root = at + host.grids[index]?.origin.orZero()
            if (host.itemAt(root, index) == null) onEmptyHeld(Rect(root, Size(1f, 1f)))
          },
          onTap = { if (editing) env.actions.onSelect(null) },
        )
      },
  ) {
    val cellW = maxWidth / columns
    val cellH = minOf(maxHeight / rows, settings.rowHeightDp.dp)
    val cellWpx = with(density) { cellW.toPx() }
    val cellHpx = with(density) { cellH.toPx() }
    Box(Modifier.fillMaxSize().onGloballyPositioned { host.grids[index] = GridBounds(it.positionInRoot(), cellWpx, cellHpx) })
    // Where the item being moved would land: a plain tone, as a free place.
    val target = drag?.takeIf { !it.armed && !it.dropped && it.page == index && it.merge == null }
    if (target != null) {
      val off by animateIntOffsetAsState(with(density) { IntOffset((cellW * target.col).roundToPx(), (cellH * target.row).roundToPx()) }, motion.tweenOrSnap(settings.reflowMillis, easing = MedraEase), label = "target")
      Box(Modifier.offset { off }.size(cellW * target.width, cellH * target.height).padding(4.dp).background(colors.onSurface.copy(alpha = 0.06f), RoundedCornerShape(22.dp)))
    }
    page.items.forEach { p ->
      key(p.id) {
        ItemFrame(
          p, index, cellW, cellH, cellWpx, cellHpx, env, host, editing,
          selected = selected == p.id,
          hidden = drag?.let { !it.armed && !it.dropped && it.id == p.id } == true,
          mergeTarget = drag?.let { it.merge == p.id && it.mergeArmed } == true,
          wobble = wobble,
          onHeld = onHeld,
          onOpenFolder = onOpenFolder,
        )
      }
    }
  }
}

private fun Offset?.orZero(): Offset = this ?: Offset.Zero

/**
 * An item at its place: it slides when it moves and grows when it is resized, on Medra's curve. While editing it sits on a
 * calm tone with a "−" at its top left, and a chosen widget or block shows a handle at its bottom right to resize it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemFrame(
  p: Placed,
  pageIndex: Int,
  cellW: Dp,
  cellH: Dp,
  cellWpx: Float,
  cellHpx: Float,
  env: PageEnv,
  host: GridHost,
  editing: Boolean,
  selected: Boolean,
  hidden: Boolean,
  mergeTarget: Boolean,
  wobble: State<Float>?,
  onHeld: (Placed, Rect) -> Unit,
  onOpenFolder: (String) -> Unit,
) {
  val settings = env.settings
  val actions = env.actions
  val motion = LocalMotion.current
  val density = LocalDensity.current
  val colors = MaterialTheme.colorScheme
  // The size the handle is showing while it is dragged, before it is let go.
  var preview by remember(p.width, p.height) { mutableStateOf(p.width to p.height) }
  val spec = motion.tweenOrSnap<IntOffset>(settings.reflowMillis, easing = MedraEase)
  val offset by animateIntOffsetAsState(with(density) { IntOffset((cellW * p.col).roundToPx(), (cellH * p.row).roundToPx()) }, spec, label = "slot")
  val w by animateDpAsState(cellW * preview.first, motion.tweenOrSnap(settings.reflowMillis, easing = MedraEase), label = "width")
  val h by animateDpAsState(cellH * preview.second, motion.tweenOrSnap(settings.reflowMillis, easing = MedraEase), label = "height")
  val toneAlpha by animateFloatAsState(
    when { mergeTarget -> 0.16f; selected -> 0.12f; editing -> settings.editToneAlpha; else -> 0f },
    motion.tweenOrSnap(motion.pressMillis, easing = MedraEase), label = "edit tone",
  )
  val grow by animateFloatAsState(if (mergeTarget) 1.08f else 1f, motion.tweenOrSnap(motion.pressMillis * 2, easing = MedraEase), label = "merge")
  val seed = remember(p.id) { wobbleSeed(p.id) }
  val box = remember { RectBox() }
  DisposableEffect(p.id) { onDispose { host.items.remove(p.id); host.handles.remove(p.id); host.scrollers.remove(p.id) } }
  val name = itemName(p.item, env.entries)
  val a11y = itemActions(p, editing, settings, actions, name)
  val tone = colors.onSurface
  Box(
    Modifier.offset { offset }.size(w, h)
      .onGloballyPositioned {
        box.rect = it.boundsInRoot()
        host.items[p.id] = pageIndex to box.rect
        if (p.item is HomeItem.Stack || (p.item as? HomeItem.Block)?.kind == BlockKind.DayCard) host.scrollers[p.id] = box.rect else host.scrollers.remove(p.id)
      }
      .graphicsLayer {
        alpha = if (hidden) 0f else 1f
        scaleX = grow
        scaleY = grow
        val phase = wobble?.value
        rotationZ = if (phase != null && editing) wobbleAngle(phase, seed, settings.wobbleDegrees) else 0f
      }
      .semantics { customActions = a11y },
  ) {
    // An icon's tone sits behind the icon and its name only, not the whole cell; a bigger item's is a little lighter.
    val toneW = if (p.item.isIcon) minOf(w, env.iconSize + 28.dp) else w
    val toneH = if (p.item.isIcon) minOf(h, env.iconSize + 20.dp + if (env.labels) 26.dp else 0.dp) else h
    Box(
      Modifier.fillMaxSize().padding(if (p.item.isIcon) 2.dp else 4.dp)
        .drawBehind {
          if (toneAlpha > 0f) {
            val tw = toneW.toPx().coerceAtMost(size.width)
            val th = toneH.toPx().coerceAtMost(size.height)
            val a = if (p.item.isIcon || selected || mergeTarget) toneAlpha else toneAlpha * 0.7f
            drawRoundRect(tone.copy(alpha = a), topLeft = Offset((size.width - tw) / 2, (size.height - th) / 2), size = Size(tw, th), cornerRadius = CornerRadius(22.dp.toPx()))
          }
        },
    ) {
      when (val item = p.item) {
        is HomeItem.App, is HomeItem.MiniApp -> {
          val entry = env.entries[item.id]
          if (entry != null) IconTile(entry, env, editing, onClick = { if (editing) actions.onAppMenu(entry, box.rect) else actions.onOpen(entry) }, onLongClick = { onHeld(p, box.rect) })
        }
        is HomeItem.Folder -> FolderTile(item, env, onClick = { onOpenFolder(item.id) }, onLongClick = { onHeld(p, box.rect) })
        is HomeItem.Widget -> {
          Box(Modifier.fillMaxSize().holdWatch(!editing) { onHeld(p, box.rect) }) { HostedWidgetView(item, w - 8.dp, h - 8.dp, settings.widgets) }
          EditCover(editing, name, onClick = { actions.onSelect(p.id) }, onLongClick = { onHeld(p, box.rect) })
        }
        is HomeItem.Stack -> {
          Box(Modifier.fillMaxSize().holdWatch(!editing) { onHeld(p, box.rect) }) { StackView(item, w - 8.dp, h - 8.dp, env.hour, settings.widgets) { actions.onShowInStack(item.id, it) } }
          EditCover(editing, name, onClick = { actions.onSelect(p.id) }, onLongClick = { onHeld(p, box.rect) })
        }
        is HomeItem.Block -> {
          // Text over a photo sits on glass: the blocks without a tray of their own get one while a photo is behind them.
          // The day card's own pieces bring their trays; only its small actions take glass (DayCardSection).
          val glass = settings.photoGlass(env.look)
          val trayless = item.kind != BlockKind.Ask && item.kind != BlockKind.DayCard
          val claim = remember(p.id) { HoldClaim() }
          Box(
            Modifier.fillMaxSize()
              .then(if (trayless) Modifier.photoGlass(glass, corner = 22.dp) else Modifier)
              .holdWatch(!editing, claim) { onHeld(p, box.rect) },
          ) {
            androidx.compose.runtime.CompositionLocalProvider(LocalHoldClaim provides claim) { BlockContent(item.kind, editing, env.feed, env.minis.map { it.entry() }, env.look, env.iconSize, settings.recentWords, actions.blocks, env.dayCard, glass) }
          }
          EditCover(editing, name, onClick = { actions.onSelect(p.id) }, onLongClick = { onHeld(p, box.rect) })
        }
      }
    }
    if (editing && !hidden) {
      val removeLabel = stringResource(R.string.remove_item_from_home, name)
      // Its centre sits on the top left corner of the item's tone.
      val inset = if (p.item.isIcon) 2.dp else 4.dp
      RemoveBadge(removeLabel, Modifier.align(Alignment.TopStart).offset(x = maxOf((w - toneW) / 2, inset) - 18.dp, y = maxOf((h - toneH) / 2, inset) - 18.dp)) { actions.onRemove(p.id) }
      if (selected && p.item.resizable) {
        val sizes = settings.sizes(p.item)
        ResizeHandle(
          label = stringResource(R.string.resize_item, name),
          sizeDp = settings.handleDp,
          modifier = Modifier.align(Alignment.BottomEnd).onGloballyPositioned { host.handles[p.id] = it.boundsInRoot() },
          onDrag = { dx, dy ->
            val (nw, nh) = resizedSpan(p.width, p.height, dx, dy, cellWpx, cellHpx)
            val (fw, fh) = env.settings.fitSize(p.item, nw, nh)
            preview = fw.coerceIn(sizes.minColumns, minOf(sizes.maxColumns, env.settings.appColumns, 99)) to fh.coerceIn(sizes.minRows, minOf(sizes.maxRows, 99))
          },
          onEnd = { if (preview != (p.width to p.height)) actions.onResize(p.id, preview.first, preview.second) },
        )
      } else {
        host.handles.remove(p.id)
      }
    }
  }
}

/** While editing, a widget or block is covered so its own taps do not go through: a tap chooses it, a hold picks it up. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EditCover(editing: Boolean, name: String, onClick: () -> Unit, onLongClick: () -> Unit) {
  if (!editing) return
  Box(
    Modifier.fillMaxSize().combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = name, onClick = onClick, onLongClick = onLongClick)
      .semantics { contentDescription = name },
  )
}

/** An app's icon and, unless they are off, its name under it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun IconTile(app: AppEntry, env: PageEnv, editing: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
  val opens = stringResource(R.string.open_app, app.label)
  val menuLabel = stringResource(R.string.app_menu, app.label)
  // A Medra app's page grows out of its icon.
  val origin = app.mini?.let { Modifier.opensFrom(appOriginKey(it.app), 20.dp) } ?: Modifier
  Column(
    Modifier.fillMaxSize().then(origin)
      .combinedClickable(onClickLabel = if (editing) menuLabel else opens, onClick = onClick, onLongClickLabel = menuLabel, onLongClick = onLongClick)
      .semantics(mergeDescendants = true) { contentDescription = app.label },
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    AppIconImage(app, Modifier, env.iconSize, env.look.iconStyle, env.look.tint)
    if (env.labels) FadingText(app.label, Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp), MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
  }
}

/** A folder: a tile of the icon's size holding its first four apps, small, and its name under it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderTile(folder: HomeItem.Folder, env: PageEnv, onClick: () -> Unit, onLongClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val size = env.iconSize
  val name = folder.name.ifBlank { stringResource(R.string.folder) }
  val label = pluralStringResource(R.plurals.folder_of, folder.apps.size, name, folder.apps.size)
  val paint = iconPaint(env.look.iconStyle, env.look.tint)
  Column(
    Modifier.fillMaxSize().combinedClickable(onClickLabel = label, onClick = onClick, onLongClick = onLongClick).semantics(mergeDescendants = true) { contentDescription = label },
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Box(Modifier.size(size).background(paint?.tile ?: colors.surfaceVariant, RoundedCornerShape(size * 0.28f)).padding(size * 0.12f)) {
      val mini = (size - size * 0.24f - 4.dp) / 2
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        folder.apps.take(4).chunked(2).forEach { row ->
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            row.forEach { app -> env.entries[app.id]?.let { AppIconImage(it, Modifier, mini, env.look.iconStyle, env.look.tint) } ?: Spacer(Modifier.size(mini)) }
          }
        }
      }
    }
    if (env.labels) FadingText(name, Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp), MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
  }
}

/** The item being moved, drawn at the finger: an icon as itself, anything bigger as a raised tone with its name. */
@Composable
private fun DragGhost(d: Drag, entries: Map<String, AppEntry>, look: HomeLook, iconSize: Dp, labels: Boolean) {
  val density = LocalDensity.current
  val colors = MaterialTheme.colorScheme
  val wDp = with(density) { d.size.width.toDp() }
  val hDp = with(density) { d.size.height.toDp() }
  Box(
    Modifier.offset { IntOffset((d.pointer.x - d.grab.x).roundToInt(), (d.pointer.y - d.grab.y).roundToInt()) }.requiredSize(wDp, hDp)
      .graphicsLayer { scaleX = 1.06f; scaleY = 1.06f; alpha = 0.92f },
    contentAlignment = Alignment.Center,
  ) {
    val entry = entries[d.id]
    when {
      entry != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
        AppIconImage(entry, Modifier, iconSize, look.iconStyle, look.tint)
        if (labels) FadingText(entry.label, Modifier.padding(top = 6.dp), MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
      }
      else -> Box(
        Modifier.fillMaxSize().padding(4.dp).background(colors.surfaceVariant, RoundedCornerShape(22.dp)).border(1.dp, colors.outlineVariant, RoundedCornerShape(22.dp)),
        contentAlignment = Alignment.Center,
      ) {
        Text(itemName(d.item, entries), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
      }
    }
  }
}

/** The name of an item, for its menu, TalkBack and the item being moved. */
@Composable
private fun itemName(item: HomeItem, entries: Map<String, AppEntry>): String = when (item) {
  is HomeItem.App, is HomeItem.MiniApp -> entries[item.id]?.label ?: ""
  is HomeItem.Folder -> item.name.ifBlank { stringResource(R.string.folder) }
  is HomeItem.Widget -> stringResource(R.string.widget_label)
  is HomeItem.Stack -> stringResource(R.string.widget_stack)
  is HomeItem.Block -> stringResource(blockName(item.kind))
}

/** TalkBack's actions on an item: while editing, move it a cell each way, make it bigger or smaller, take it off. */
@Composable
private fun itemActions(p: Placed, editing: Boolean, settings: HomeSettings, actions: HomeActions, name: String): List<CustomAccessibilityAction> {
  val up = stringResource(R.string.move_up)
  val down = stringResource(R.string.move_down)
  val left = stringResource(R.string.move_left)
  val right = stringResource(R.string.move_right)
  val wider = stringResource(R.string.make_wider)
  val narrower = stringResource(R.string.make_narrower)
  val taller = stringResource(R.string.make_taller)
  val shorter = stringResource(R.string.make_shorter)
  val remove = stringResource(R.string.remove_item_from_home, name)
  val edit = stringResource(R.string.edit_home)
  if (!editing) return listOf(CustomAccessibilityAction(edit) { actions.onEditing(true); true })
  return buildList {
    add(CustomAccessibilityAction(up) { actions.onNudge(p.id, -1, 0); true })
    add(CustomAccessibilityAction(down) { actions.onNudge(p.id, 1, 0); true })
    add(CustomAccessibilityAction(left) { actions.onNudge(p.id, 0, -1); true })
    add(CustomAccessibilityAction(right) { actions.onNudge(p.id, 0, 1); true })
    if (p.item.resizable) {
      val s = settings.sizes(p.item)
      if (p.width < s.maxColumns) add(CustomAccessibilityAction(wider) { actions.onResize(p.id, p.width + 1, p.height); true })
      if (p.width > s.minColumns) add(CustomAccessibilityAction(narrower) { actions.onResize(p.id, p.width - 1, p.height); true })
      if (p.height < s.maxRows) add(CustomAccessibilityAction(taller) { actions.onResize(p.id, p.width, p.height + 1); true })
      if (p.height > s.minRows) add(CustomAccessibilityAction(shorter) { actions.onResize(p.id, p.width, p.height - 1); true })
    }
    add(CustomAccessibilityAction(remove) { actions.onRemove(p.id); true })
  }
}

/** The menu held open at a widget, a stack, a folder or a block (an app's own menu belongs to the navigation). */
@Composable
private fun rememberItemMenu(settings: HomeSettings, actions: HomeActions, onOpenFolder: (String) -> Unit): (Placed, Rect, Map<String, AppEntry>) -> Unit {
  val menus = LocalHeldMenus.current
  val density = LocalDensity.current
  val s = MenuStrings.of()
  val latest by rememberUpdatedState(actions)
  return remember(menus, s) {
    { p, rect, _ ->
      val a = latest
      val radius = with(density) { 22.dp.toPx() }
      val resizable = p.item.resizable && settings.sizes(p.item).let { it.minColumns < it.maxColumns || it.minRows < it.maxRows }
      val resize = MenuItem(s.resize, "scaling") { a.onEditing(true); a.onSelect(p.id) }
      val edit = MenuItem(s.editHome, "pencil") { a.onSelect(null); a.onEditing(true) }
      val items = buildList {
        when (val item = p.item) {
          is HomeItem.Folder -> { add(MenuItem(s.open, "folder-open") { onOpenFolder(item.id) }); add(edit); add(MenuItem(s.removeFolder, "circle-minus") { a.onRemove(item.id) }) }
          is HomeItem.Widget -> {
            add(edit)
            if (resizable) add(resize)
            // The sizes the settings offer, as on an iPhone: a tap makes it that size where it is.
            if (resizable) dev.medra.app.settings.widgetSizeChoices(settings.widgets, settings.appColumns).filter { it.columns != p.width || it.rows != p.height }
              .forEach { span -> add(MenuItem(s.size.format(span.columns, span.rows), "scaling") { a.onResize(item.id, span.columns, span.rows) }) }
            a.onPinToLauncher?.takeIf { item.provider.startsWith(s.packageName + "/") }?.let { pin -> add(MenuItem(s.pin, "smartphone") { pin(item) }) }
            add(MenuItem(s.remove, "circle-minus") { a.onRemove(item.id) })
          }
          is HomeItem.Stack -> {
            add(edit)
            if (resizable) add(resize)
            add(MenuItem(if (item.rotate) s.rotateOff else s.rotateOn, "clock") { a.onRotate(item.id, !item.rotate) })
            item.widgets.getOrNull(item.current)?.let { w -> add(MenuItem(s.unstack, "layers") { a.onTakeOutOfStack(item.id, w.id) }) }
            add(MenuItem(s.removeStack, "circle-minus") { a.onRemove(item.id) })
          }
          is HomeItem.Block -> { add(edit); if (resizable) add(resize); add(MenuItem(s.remove, "circle-minus") { a.onRemove(item.id) }) }
          else -> add(edit)
        }
      }
      menus?.show(HeldMenu(rect, s.menuLabel, radius = radius, items = items))
    }
  }
}

/** The words of the item menus, read once while composing so the menu itself can be built outside of it. */
private data class MenuStrings(
  val editHome: String, val resize: String, val remove: String, val removeStack: String, val removeFolder: String, val open: String,
  val pin: String, val rotateOn: String, val rotateOff: String, val unstack: String, val menuLabel: String, val packageName: String,
  /** "2 × 1": one of the sizes a widget's menu offers, from its columns and rows. */
  val size: String = "%1\$d × %2\$d",
) {
  companion object {
    @Composable
    fun of(): MenuStrings = MenuStrings(
      stringResource(R.string.edit_home), stringResource(R.string.resize), stringResource(R.string.remove_from_home), stringResource(R.string.remove_stack),
      stringResource(R.string.remove_folder), stringResource(R.string.open_folder), stringResource(R.string.add_to_phone_home), stringResource(R.string.rotate_on),
      stringResource(R.string.rotate_off), stringResource(R.string.take_out_of_stack), stringResource(R.string.item_menu), androidx.compose.ui.platform.LocalContext.current.packageName, stringResource(R.string.widget_size),
    )
  }
}

/** The words of the empty space's menu, read while composing. */
private data class EmptyMenuLabels(val edit: String, val add: String, val customize: String, val settings: String, val menu: String) {
  companion object {
    @Composable
    fun of(): EmptyMenuLabels =
      EmptyMenuLabels(stringResource(R.string.edit_home), stringResource(R.string.add), stringResource(R.string.customize), stringResource(R.string.medra_settings), stringResource(R.string.home_menu))
  }
}

private fun emptyMenu(at: Rect, editing: Boolean, onEdit: () -> Unit, onAdd: () -> Unit, onCustomize: () -> Unit, onSettings: () -> Unit, labels: EmptyMenuLabels): HeldMenu =
  HeldMenu(at, labels.menu, items = buildList {
    if (!editing) add(MenuItem(labels.edit, "pencil", onSelect = onEdit))
    add(MenuItem(labels.add, "plus", onSelect = onAdd))
    add(MenuItem(labels.customize, "palette", onSelect = onCustomize))
    add(MenuItem(labels.settings, "settings", onSelect = onSettings))
  })

/** A box on screen kept for later, outside of composition state. */
internal class RectBox {
  var rect = Rect.Zero
}

/** The small "−" on an item while editing: it takes it off the home (an app stays installed, and in the drawer). */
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

/** The corner handle of a chosen widget or block: dragging it makes the item bigger or smaller, cell by cell. */
@Composable
private fun ResizeHandle(label: String, sizeDp: Int, modifier: Modifier, onDrag: (Float, Float) -> Unit, onEnd: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  var dx by remember { mutableFloatStateOf(0f) }
  var dy by remember { mutableFloatStateOf(0f) }
  Box(
    modifier.size(sizeDp.dp).offset(x = 8.dp, y = 8.dp)
      .pointerInput(Unit) {
        detectDragGestures(
          onDragStart = { dx = 0f; dy = 0f },
          onDragEnd = onEnd,
          onDragCancel = onEnd,
        ) { change, amount ->
          change.consume()
          dx += amount.x
          dy += amount.y
          onDrag(dx, dy)
        }
      }
      .semantics { contentDescription = label },
    contentAlignment = Alignment.Center,
  ) {
    Box(Modifier.size(24.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
      lucide("move-diagonal-2")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onPrimary) }
    }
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
 * The top of the home while it is edited: Add and Customize at the left, Done (the one strong tone) at the right. They
 * are icons with their names for TalkBack, so no word breaks on a narrow phone or in a longer language.
 */
@Composable
private fun EditBar(onAdd: () -> Unit, onCustomize: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  Row(
    modifier.fillMaxWidth().semantics { isTraversalGroup = true; traversalIndex = -1f },
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    BarButton("plus", stringResource(R.string.add), colors.surfaceVariant, colors.onSurface, onAdd)
    BarButton("palette", stringResource(R.string.customize), colors.surfaceVariant, colors.onSurface, onCustomize)
    Spacer(Modifier.weight(1f))
    BarButton("check", stringResource(R.string.done), colors.primary, colors.onPrimary, onDone)
  }
}

@Composable
private fun BarButton(icon: String, label: String, fill: androidx.compose.ui.graphics.Color, ink: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
  Box(
    Modifier.size(48.dp).background(fill, CircleShape).pressTone(CircleShape, onClick = onClick).semantics { contentDescription = label; role = Role.Button },
    contentAlignment = Alignment.Center,
  ) {
    lucide(icon)?.let { Icon(it, null, Modifier.size(22.dp), tint = ink) }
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
