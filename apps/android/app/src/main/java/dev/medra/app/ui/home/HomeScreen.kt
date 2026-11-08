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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.AppEntry
import dev.medra.app.data.MedraApp
import dev.medra.app.settings.HomeSettings
import dev.medra.app.ui.actions.ConfirmButton
import dev.medra.app.ui.apps.appOriginKey
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.motion.LocalHeldMenus
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.ScreenWipe
import dev.medra.app.ui.motion.opensFrom
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.rememberScreenWipe
import dev.medra.app.ui.motion.tweenOrSnap
import dev.medra.app.ui.render.lucide
import java.time.LocalDateTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** What the zoomed-out pages do to the pages themselves: add one, take one off, move one. */
class PageActions(val onAdd: () -> Unit = {}, val onRemove: (Int) -> Unit = {}, val onMove: (from: Int, to: Int) -> Unit = { _, _ -> })

/** What a drag that crosses the dock does: into it at a place, along it, out of it onto a cell, or in from the drawer. */
class DropActions(
  val onToDock: (id: String, at: Int) -> Unit = { _, _ -> },
  val onToDockItem: (HomeItem, at: Int) -> Unit = { _, _ -> },
  val onMoveInDock: (id: String, to: Int) -> Unit = { _, _ -> },
  val onFromDockTo: (id: String, page: Int, row: Int, col: Int) -> Unit = { _, _, _, _ -> },
  /** Something from the drawer let go over a cell; [onto] is the icon or widget it was held over long enough to join. */
  val onDropIn: (HomeItem, page: Int, row: Int, col: Int, onto: String?) -> Boolean = { _, _, _, _, _ -> false },
)

/** One UI's Select: choosing icons, then making a folder of them or taking them off together. */
class ChoosingActions(
  val onStart: (String) -> Unit = {},
  val onToggle: (String) -> Unit = {},
  val onStop: () -> Unit = {},
  val onGroup: () -> Unit = {},
  val onRemove: () -> Unit = {},
)

/** What the home asks the person's choices to do, so the screen holds none of the layout itself. */
@Stable
class HomeActions(
  val onOpen: (AppEntry) -> Unit,
  /** Zooms the pages out (true) or back in. */
  val onEditing: (Boolean) -> Unit,
  /** The widget or block whose handles show, or none. */
  val onSelect: (String?) -> Unit,
  val onMoveTo: (id: String, page: Int, row: Int, col: Int) -> Unit,
  val onNudge: (id: String, dRow: Int, dCol: Int) -> Unit,
  val onResize: (id: String, columns: Int, rows: Int) -> Unit,
  val onResizeTo: (id: String, row: Int, col: Int, columns: Int, rows: Int) -> Unit = { _, _, _, _, _ -> },
  val onMerge: (dragged: String, onto: String) -> Unit,
  val onRemove: (String) -> Unit,
  val onTakeOutOfFolder: (folder: String, app: String) -> Unit,
  val onTakeOutOfStack: (stack: String, widget: String) -> Unit,
  val onShowInStack: (stack: String, index: Int) -> Unit,
  val onRotate: (stack: String, on: Boolean) -> Unit,
  /** One of Medra's widgets gets a background or none. */
  val onPieceBackground: (HomeItem.Piece, on: Boolean) -> Unit = { _, _ -> },
  val onRenameFolder: (folder: String, name: String) -> Unit,
  val onAddBlock: (BlockKind, page: Int) -> Unit,
  /** One of Medra's widgets picked in the widget picker, for [page] first. */
  val onAddPiece: (dev.medra.app.data.MedraWidget, page: Int) -> Unit = { _, _ -> },
  val onTakeOutOfGroup: (group: String, piece: String) -> Unit = { _, _ -> },
  val onShowInGroup: (group: String, index: Int) -> Unit = { _, _ -> },
  val onAddGeneric: (kind: String, values: Map<String, String>, page: Int) -> Unit = { _, _, _ -> },
  val onUpdateGeneric: (id: String, values: Map<String, String>) -> Unit = { _, _ -> },
  /** The widget picker opened on [page]: a widget picked there goes to that page first. */
  val onAddingOn: (page: Int) -> Unit,
  val onLook: (HomeLook) -> Unit,
  /** A look that only shows while a slider moves; [onLook] keeps the last one. */
  val onLookPreview: (HomeLook) -> Unit = onLook,
  val onPickPhoto: () -> Unit,
  val onSettings: () -> Unit,
  /** Shows the app's own popup at its icon (its shortcuts, Select, Remove, App info, Uninstall), whose box on screen is given. */
  val onAppMenu: (AppEntry, Rect) -> Unit,
  /** Asks the phone's launcher to pin one of Medra's widgets too; null when it cannot (Medra is that launcher). */
  val onPinToLauncher: ((HomeItem.Widget) -> Unit)? = null,
  /** A widget's own settings screen, opened again; null when it has none. */
  val widgetSettings: (HomeItem.Widget) -> (() -> Unit)? = { null },
  val onOpenShortcut: (HomeItem.Shortcut, Rect) -> Unit = { _, _ -> },
  val pages: PageActions = PageActions(),
  val drops: DropActions = DropActions(),
  val choosing: ChoosingActions = ChoosingActions(),
  val blocks: BlockActions = BlockActions(),
)

/** The panels the zoomed-out view's buttons open over the home: wallpapers, and the home's own settings. */
enum class HomePanel { Wallpapers, Settings }

/**
 * Lays the home out at the height [height] gives (homeRoom), top first, whatever room it has now, so the pages do not
 * squeeze and stretch while the dock and the bar fold and unfold around it. Zero follows the room it has.
 */
fun Modifier.keepHeight(height: () -> Int): Modifier = layout { measurable, constraints ->
  val kept = height()
  val inner = if (kept > 0 && constraints.hasBoundedHeight) constraints.copy(minHeight = kept, maxHeight = kept) else constraints
  val placeable = measurable.measure(inner)
  layout(constraints.maxWidth.takeIf { constraints.hasBoundedWidth } ?: placeable.width, if (constraints.hasBoundedHeight) constraints.maxHeight else placeable.height) { placeable.place(0, 0) }
}

/**
 * The home: pages of a free grid you swipe through, with dots under them. Anything sits at any cell (apps, folders, widgets,
 * stacks of widgets, shortcuts and Medra's own blocks), empty cells stay empty. Editing follows One UI: holding the
 * background zooms the pages out with Wallpapers, Widgets and Settings under them; holding anything else shows a small
 * popup by it (and a widget's resize handles), and moving the finger from the hold drags it. The dock belongs to the
 * navigation, which folds it; the drawer comes up from the bottom.
 */
@Composable
fun HomeScreen(
  model: HomeModel,
  editing: Boolean,
  selected: String?,
  settings: HomeSettings,
  actions: HomeActions,
  revealPage: Flow<Int>,
  modifier: Modifier = Modifier,
  feed: HomeFeed = HomeFeed(),
  /** Medra's widgets as the server lists them (`GET /widgets`), for drawing each one and for the widget picker; null until read. */
  widgets: dev.medra.app.data.WidgetsList? = null,
  /** The Medra apps the person has, for the apps block. */
  minis: List<MedraApp> = emptyList(),
  /** Medra's own widgets, first in the widget picker. */
  widgetOffers: List<WidgetOffer> = emptyList(),
  /** The other apps' widgets, read when the picker opens. */
  otherWidgets: () -> List<WidgetGroup> = { emptyList() },
  /** The drawer, which a swipe up on the pages pulls up with the finger. */
  drawer: DrawerSheetState? = null,
  /** Fires with the home's panel to open (asked from the home's group of Medra's settings). */
  customizeRequests: Flow<HomePanel> = emptyFlow(),
  /** Fires with a folder to open (one in the dock is tapped there). */
  folderRequests: Flow<String> = emptyFlow(),
  /** The icons chosen with Select, or null when nothing is being chosen. */
  choosing: Set<String>? = null,
  /** What the pages share with the dock and the drawer about drags between them. */
  drags: HomeDrags = remember { HomeDrags() },
) {
  val layout = model.layout
  val look = layout.look
  val cols = layout.columns.coerceAtLeast(1)
  val rows = layout.rows.coerceAtLeast(1)
  val density = LocalDensity.current
  val haptic = LocalHapticFeedback.current
  val menus = LocalHeldMenus.current
  val motion = LocalMotion.current
  val colors = MaterialTheme.colorScheme
  val wipe = rememberScreenWipe()
  val scope = rememberCoroutineScope()
  val slopPx = with(density) { settings.drawer.pullSlopDp.dp.toPx() }
  val iconSize = (if (look.largeIcons) settings.largeIconSizeDp else settings.iconSizeDp).dp
  val labels = look.labels && !look.largeIcons
  // What belongs to an optional feature the server lists as off is left out (features/Features.kt).
  val features by dev.medra.app.features.Features.states.collectAsState()

  var drag by remember { mutableStateOf<Drag?>(null) }
  var picking by remember { mutableStateOf(false) }
  // A generic piece being changed: the text whose words are asked again, or the image whose picture is chosen again.
  var editingText by remember { mutableStateOf<HomeItem.Generic?>(null) }
  var replacingImage by remember { mutableStateOf<String?>(null) }
  var photoRequest by remember { mutableStateOf(0) }
  var panel by remember { mutableStateOf<HomePanel?>(null) }
  // A panel shows the home at rest, so the zoomed-out view steps back while it is open and comes back when it closes.
  var resumeEditing by remember { mutableStateOf(false) }
  var customizeTab by rememberSaveable { mutableStateOf(CustomizeTab.Wallpaper) }
  var openFolder by remember { mutableStateOf<String?>(null) }
  // A page held in the zoomed-out view, being moved, and how far the finger took it since its last step.
  var reordering by remember { mutableStateOf<Int?>(null) }
  var reorderDx by remember { mutableFloatStateOf(0f) }
  val latestLayout by rememberUpdatedState(layout)
  val latestEditing by rememberUpdatedState(editing)
  val latestChoosing by rememberUpdatedState(choosing)
  val latestActions by rememberUpdatedState(actions)
  val host = remember { GridHost() }
  val hour = rememberHour()

  // While something is dragged there is one empty page after the last, to start a new one on; zoomed out, the last place is
  // the "+" that adds a page.
  val dragging = drag?.let { !it.armed && !it.dropped } == true
  val pageCount = (layout.pages.size + if (editing || dragging) 1 else 0).coerceAtLeast(1)
  val count by rememberUpdatedState(pageCount)
  val pagerState = rememberPagerState { count }
  val zoom by animateFloatAsState(if (editing) settings.overviewScale else 1f, motion.tweenOrSnap(motion.openMillis, easing = MedraEase), label = "zoom")
  val progress = if (settings.overviewScale >= 1f) 0f else ((1f - zoom) / (1f - settings.overviewScale)).coerceIn(0f, 1f)

  // What the pages show: during a drag, what is in the way has already stepped aside for the one being moved.
  val shown by remember(layout) {
    derivedStateOf {
      val d = drag
      // Over something it could join, nothing steps aside: the wait there decides between joining it and moving on.
      if (d == null || d.armed || d.page < 0 || d.merge != null || d.outside != null) layout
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
    val a = latestActions
    val o = d.outside
    val root = d.pointer + host.rootPos
    val target = d.merge?.takeIf { d.mergeArmed }
    when {
      // Over the dock: into it at the place it was let go, or along it when it came from there.
      drags.overDock(root) -> {
        val at = drags.dockIndexAt(root.x)
        when {
          o?.from == DragFrom.Dock -> a.drops.onMoveInDock(d.id, at)
          o != null -> a.drops.onToDockItem(d.item, at)
          d.item.dockable -> a.drops.onToDock(d.id, at)
        }
        drag = null
      }
      o != null && d.page >= 0 -> {
        if (o.from == DragFrom.Dock) a.drops.onFromDockTo(d.id, d.page, d.row, d.col) else a.drops.onDropIn(d.item, d.page, d.row, d.col, target)
        drag = null
      }
      o != null -> drag = null
      target != null -> a.onMerge(d.id, target)
      d.page >= 0 && latestLayout.moveTo(d.id, d.page, d.row, d.col) != latestLayout -> a.onMoveTo(d.id, d.page, d.row, d.col)
      else -> drag = null
    }
    if (o != null) drags.outside = null
  }

  fun startDrag(p: Placed, rect: Rect, armed: Boolean) {
    drag = Drag(p.id, p.item, p.width, p.height, grab = host.last + host.rootPos - rect.topLeft).also {
      it.armed = armed
      it.start = host.last
      it.pointer = host.last
      it.size = rect.size
    }
  }

  val holdWords = HoldAction.entries.associateWith { stringResource(it.label) }
  val itemMenuLabel = stringResource(R.string.item_menu)
  val packageName = LocalContext.current.packageName
  val opener = LocalOpener.current

  /** What holding a widget, a stack, a block, a folder or a shortcut shows (an app's popup belongs to the navigation). */
  fun itemPopup(p: Placed, rect: Rect) {
    val a = latestActions
    val item = p.item
    val widget = item as? HomeItem.Widget
    val configure = widget?.let { a.widgetSettings(it) }
    val sizes = settings.sizes(item)
    val hold = holdOf(
      holdKindOf(item),
      HoldFacts(
        configurable = configure != null,
        pinnable = widget != null && a.onPinToLauncher != null && widget.provider.startsWith("$packageName/"),
        resizable = item.resizable && (sizes.minColumns < sizes.maxColumns || sizes.minRows < sizes.maxRows),
        rotating = (item as? HomeItem.Stack)?.rotate == true,
        background = (item as? HomeItem.Piece)?.let { widgets?.of(it.key)?.background },
        editable = item is HomeItem.Generic && item.kind in setOf(GenericPieces.TEXT, GenericPieces.IMAGE, GenericPieces.COUNTER),
        resettable = item is HomeItem.Generic && item.kind == GenericPieces.COUNTER,
      ),
    )
    a.onSelect(if (hold.handles) p.id else null)
    val radius = with(density) { 22.dp.toPx() }
    menus?.show(
      heldMenuOf(hold, rect, itemMenuLabel, radius, { holdWords[it].orEmpty() }, run = { action ->
        when (action) {
          HoldAction.Select -> a.choosing.onStart(p.id)
          HoldAction.Remove, HoldAction.RemoveFolder, HoldAction.RemoveFromHome -> a.onRemove(p.id)
          HoldAction.WidgetSettings -> configure?.invoke()
          HoldAction.PinToPhone -> widget?.let { w -> a.onPinToLauncher?.invoke(w) }
          HoldAction.RotateOn -> a.onRotate(p.id, true)
          HoldAction.RotateOff -> a.onRotate(p.id, false)
          HoldAction.TakeOutOfStack -> (item as? HomeItem.Stack)?.let { s -> s.widgets.getOrNull(s.current)?.let { a.onTakeOutOfStack(s.id, it.id) } }
          HoldAction.ChangeByTalking -> (item as? HomeItem.Piece)?.let { piece -> opener?.invoke(OpenRequest.Chat(app = piece.app)) }
          HoldAction.TakeOutOfGroup -> (item as? HomeItem.Group)?.let { g -> g.pieces.getOrNull(g.current)?.let { a.onTakeOutOfGroup(g.id, it.id) } }
          HoldAction.ResetCounter -> a.onUpdateGeneric(item.id, mapOf("count" to "0"))
          HoldAction.EditPiece -> (item as? HomeItem.Generic)?.let { g -> if (g.kind == GenericPieces.TEXT || g.kind == GenericPieces.COUNTER) editingText = g else { replacingImage = g.id; photoRequest++ } }
          HoldAction.BackgroundOn, HoldAction.BackgroundOff -> (item as? HomeItem.Piece)?.let { piece -> a.onPieceBackground(piece, action == HoldAction.BackgroundOn) }
          else -> Unit
        }
      }),
    )
  }

  /** An item was held: its popup opens by it, and moving the finger away from the hold drags it, closing the popup. */
  fun held(p: Placed, rect: Rect) {
    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    if (latestChoosing == null) {
      val entry = model.entries[p.id]
      if (entry != null && (p.item is HomeItem.App || p.item is HomeItem.MiniApp)) { latestActions.onSelect(null); latestActions.onAppMenu(entry, rect) }
      else itemPopup(p, rect)
    }
    startDrag(p, rect, armed = true)
  }

  fun openPanel(which: HomePanel) {
    resumeEditing = latestEditing
    if (latestEditing) latestActions.onEditing(false)
    customizeTab = if (which == HomePanel.Wallpapers) CustomizeTab.Wallpaper else CustomizeTab.Icons
    panel = which
  }

  fun closePanel(resume: Boolean = true) {
    if (panel == null) return
    panel = null
    if (resume && resumeEditing) latestActions.onEditing(true)
    resumeEditing = false
  }

  LaunchedEffect(layout) { drag?.let { if (it.dropped) drag = null } }
  LaunchedEffect(Unit) { customizeRequests.collect { openPanel(it) } }
  LaunchedEffect(Unit) { folderRequests.collect { openFolder = it } }
  LaunchedEffect(Unit) {
    revealPage.collect {
      // Home goes back to the first page and closes whatever is open, a panel too.
      closePanel(resume = false)
      picking = false
      pagerState.animateScrollToPage(it.coerceIn(0, pagerState.pageCount - 1))
    }
  }
  LaunchedEffect(pagerState.settledPage) { drag?.let { if (!it.dropped && !it.armed) retarget(it) } }
  // Something held in the drawer or the dock that has started to move: the pages follow it as one of their own.
  val outside = drags.outside
  val outsideActive = outside?.active == true
  LaunchedEffect(outside, outsideActive) {
    val o = outside ?: return@LaunchedEffect
    if (!o.active) return@LaunchedEffect
    if (latestEditing) latestActions.onEditing(false)
    val b = host.grids[pagerState.currentPage]
    val cell = Size(b?.cellW ?: 200f, b?.cellH ?: 200f)
    val d = Drag(o.item.id, o.item, 1, 1, grab = Offset(cell.width / 2, cell.height / 2)).also {
      it.size = cell
      it.outside = o
      it.pointer = o.pointer - host.rootPos
    }
    drag = d
    snapshotFlow { o.pointer to o.released }.collect { (at, released) ->
      if (d.dropped) return@collect
      d.pointer = at - host.rootPos
      retarget(d)
      if (released) drop(d)
    }
  }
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
      // Over the dock the page does not turn.
      if (drags.overDock(d.pointer + host.rootPos)) { dwell.reset(); continue }
      val turn = dwell.step(edgeOf(d.pointer.x, host.rootWidth, zone), now) ?: continue
      val to = pagerState.currentPage + if (turn == Edge.Left) -1 else 1
      // Past the last page there is one page to start a new one on, and no more: turning does not make pages forever.
      if (to in 0..minOf(latestLayout.pages.size, pagerState.pageCount - 1) && !pagerState.isScrollInProgress) pagerState.animateScrollToPage(to)
    }
  }
  BackHandler(enabled = editing && panel == null && !picking && openFolder == null) { actions.onEditing(false) }
  BackHandler(enabled = panel != null) { closePanel() }
  BackHandler(enabled = choosing != null && openFolder == null) { actions.choosing.onStop() }
  BackHandler(enabled = selected != null && !editing && choosing == null) { actions.onSelect(null) }

  Box(
    modifier.fillMaxSize()
      .onGloballyPositioned { host.rootPos = it.positionInRoot(); host.rootWidth = it.size.width.toFloat() }
      .pointerInput(Unit) {
        // The drag is followed here, above the pages, because an item changes pages (and so leaves the composition it was
        // pressed in) while the finger is still down. It looks first and takes the moves only once something was picked up.
        awaitEachGesture {
          val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
          host.last = down.position
          while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            host.last = change.position
            val d = drag
            if (d != null && d.outside == null && d.armed) {
              // Held: the popup is open by the item. Letting go keeps it; moving away closes it and drags the item.
              if (!change.pressed) drag = null
              else if ((change.position - d.start).getDistance() > slopPx) {
                d.armed = false
                menus?.dismiss()
                latestActions.onSelect(null)
                change.consume()
                d.pointer = change.position
                retarget(d)
              }
            } else if (d != null && d.outside == null && !d.dropped) {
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
          enabled = { !latestEditing && drag == null && menus?.current == null && openFolder == null && !picking && panel == null && latestChoosing == null },
          // A swipe up on a stack changes its widget, and the day card scrolls: the drawer starts anywhere else.
          startsAt = { at -> !pagerState.isScrollInProgress && host.scrollers.values.none { it.contains(at + host.rootPos) } },
        ),
      ),
  ) {
    Column(Modifier.fillMaxSize()) {
      Spacer(Modifier.height(settings.topRoomDp.dp))
      BoxWithConstraints(
        Modifier.weight(1f).fillMaxWidth()
          .onGloballyPositioned { host.pagesBox = it.boundsInRoot() }
          .then(if (editing) Modifier.overviewGestures(host, pagerState, settings, latestLayout.pages.size, zoom, onTap = { target ->
            if (target >= latestLayout.pages.size) latestActions.pages.onAdd()
            else {
              scope.launch { pagerState.animateScrollToPage(target) }
              latestActions.onEditing(false)
            }
          }, onReorder = { page, dx ->
            if (page == null) { reordering = null; reorderDx = 0f; return@overviewGestures }
            if (reordering == null) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            reordering = page
            reorderDx = dx
          }, onMovePage = { from, to ->
            latestActions.pages.onMove(from, to)
            scope.launch { pagerState.scrollToPage(to) }
          }) else Modifier),
      ) {
        val fullW = maxWidth
        val fullH = maxHeight
        HorizontalPager(
          state = pagerState,
          // While a panel is open the home is a picture of the choices, not something to open: TalkBack stays in the panel.
          modifier = Modifier.fillMaxSize().then(if (panel != null) Modifier.clearAndSetSemantics {} else Modifier),
          contentPadding = PaddingValues(horizontal = fullW * (1f - zoom) / 2),
          pageSpacing = settings.overviewGapDp.dp * progress,
          userScrollEnabled = (drag == null || drag?.armed == true) && reordering == null,
          key = { "page-$it" },
        ) { page ->
          val real = page < shown.pages.size
          Box(Modifier.fillMaxSize()) {
            if (real || !editing) {
              val lift = if (reordering == page) reorderDx else 0f
              Box(
                Modifier.requiredSize(fullW, fullH).graphicsLayer {
                  scaleX = zoom * if (reordering == page) 1.03f else 1f
                  scaleY = scaleX
                  transformOrigin = TransformOrigin(0.5f, settings.overviewPivotY)
                  translationX = lift
                },
              ) {
                GridPage(
                  index = page,
                  page = shown.pages.getOrNull(page) ?: HomePage(),
                  columns = cols,
                  rows = rows,
                  env = PageEnv(settings, actions, model.entries, dev.medra.app.features.feedShown(feed, features), minis = minis, look = look, iconSize = iconSize, labels = labels, hour = hour, widgets = widgets),
                  host = host,
                  wipe = wipe,
                  zoomed = editing,
                  selected = selected,
                  choosing = choosing,
                  drag = drag,
                  onHeld = ::held,
                  onOpenFolder = { openFolder = it },
                  onEmptyHeld = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    actions.onSelect(null)
                    actions.onEditing(true)
                  },
                )
                // Zoomed out, a page is a picture: nothing on it opens or moves (the view's own gestures take the touches).
                if (editing) Box(Modifier.fillMaxSize().clearAndSetSemantics {}.pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false) } })
              }
            }
            if (progress > 0f) {
              PageCard(
                index = page,
                real = real,
                empty = shown.pages.getOrNull(page)?.items.isNullOrEmpty(),
                top = fullH * settings.overviewPivotY * (1f - zoom),
                width = fullW * zoom,
                height = fullH * zoom,
                shown = progress,
                lift = if (reordering == page) reorderDx else 0f,
                host = host,
                onRemove = { actions.pages.onRemove(page) },
                onAdd = actions.pages.onAdd,
              )
            }
          }
        }
      }
      Box(Modifier.fillMaxWidth().height(24.dp), contentAlignment = Alignment.Center) {
        // Over a photo the dots sit on a small glass, or the quiet ones would be lost in it.
        val glass = settings.photoGlass(look)
        val dotsGlass = if (glass.shows) Modifier.photoGlass(glass, corner = 12.dp).padding(horizontal = 10.dp, vertical = 5.dp) else Modifier
        val medraDot = medraDotShown(LocalMedraPage.current != null, editing)
        if (settings.pageDots && (pageCount > 1 || medraDot)) PageDots(pagerState, medraDot, Modifier.wiped(wipe).then(dotsGlass))
      }
    }
    // Zoomed out: Wallpapers, Widgets and Settings under the pages, as on One UI.
    if (progress > 0f) {
      OverviewButtons(
        shown = progress,
        onWallpapers = { openPanel(HomePanel.Wallpapers) },
        onWidgets = { picking = true; actions.onAddingOn(pagerState.currentPage.coerceAtMost(layout.pages.size)) },
        // Medra's settings, with the home's group first: the one way into them (docs/DECISIONS.md, Open).
        onSettings = { actions.onSettings() },
        // Over the page dots, which stay in sight under them.
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 32.dp),
      )
    }
    if (choosing != null) {
      ChoosingBar(
        count = choosing.size,
        onGroup = actions.choosing.onGroup,
        onRemove = actions.choosing.onRemove,
        onDone = actions.choosing.onStop,
        modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp, vertical = 8.dp),
      )
    }
    // The item being moved follows the finger above everything.
    drag?.takeIf { !it.armed && !it.dropped }?.let { d ->
      DragGhost(d, model.entries, look, iconSize, labels)
    }
    val blockNames = BlockKind.entries.associateWith { stringResource(blockName(it)) }
    val genericNames = GenericPieces.kinds.associateWith { stringResource(GenericPieces.name(it)) }
    val context = androidx.compose.ui.platform.LocalContext.current
    // The photo picker is the system's, so the home asks for no permission to read photos.
    var askText by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val pickPhoto = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
      val target = replacingImage
      replacingImage = null
      if (uri != null) scope.launch { GenericPieces.keep(context, uri)?.let { file -> if (target != null) actions.onUpdateGeneric(target, mapOf("file" to file)) else actions.onAddGeneric(GenericPieces.IMAGE, mapOf("file" to file), pagerState.currentPage) } }
    }
    androidx.compose.runtime.LaunchedEffect(photoRequest) {
      if (photoRequest > 0) pickPhoto.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val medraName = stringResource(R.string.app_name)
    editingText?.let { g -> TextPieceDialog(initial = g.values["text"].orEmpty(), onDone = { words -> editingText = null; if (!words.isNullOrBlank()) actions.onUpdateGeneric(g.id, mapOf("text" to words.trim())) }) }
    if (askText) TextPieceDialog(onDone = { words -> askText = false; if (!words.isNullOrBlank()) actions.onAddGeneric(GenericPieces.TEXT, mapOf("text" to words.trim()), pagerState.currentPage) })
    WidgetPicker(
      visible = picking,
      groups = remember(picking, widgetOffers, layout, widgets, minis) {
        if (!picking) emptyList() else medraWidgetGroups(layout, widgetOffers, widgets, minis.associate { it.id to it.icon }, settings, medraName, blockNames, onBlock = { kind -> actions.onAddBlock(kind, pagerState.currentPage) }, onPiece = { w -> actions.onAddPiece(w, pagerState.currentPage) }, genericNames = genericNames, onGeneric = { kind -> when (kind) { GenericPieces.IMAGE -> pickPhoto.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)); GenericPieces.TEXT -> askText = true; else -> actions.onAddGeneric(kind, emptyMap(), pagerState.currentPage) } }) + otherWidgets()
      }.map { g -> WidgetGroup(g.key, g.name, g.widgets.map { w -> PickerWidget(w.key, w.label, w.columns, w.rows, w.icon, w.preview) { picking = false; actions.onEditing(false); w.onPick() } }, g.packageName, g.icon) },
      onDismiss = { picking = false },
    )
    if (panel != null) {
      // Over the home and under the panel: a tap on the home closes it. Nothing on the home opens from here.
      Box(Modifier.fillMaxSize().clearAndSetSemantics {}.pointerInput(Unit) { detectTapGestures(onTap = { closePanel() }) })
    }
    CustomizePanel(
      visible = panel != null,
      look = look,
      settings = settings,
      samples = remember(model) { iconSamples(model) },
      minis = remember(model) { miniSamples(model) },
      tab = customizeTab,
      tabs = if (panel == HomePanel.Wallpapers) listOf(CustomizeTab.Wallpaper) else listOf(CustomizeTab.Icons, CustomizeTab.Theme),
      title = stringResource(if (panel == HomePanel.Wallpapers) R.string.overview_wallpapers else R.string.home_settings),
      showDockSwitch = panel == HomePanel.Settings,
      onTab = { customizeTab = it },
      onLook = actions.onLook,
      onLookPreview = actions.onLookPreview,
      onPickPhoto = actions.onPickPhoto,
      onSettings = { closePanel(resume = false); actions.onSettings() },
      onDismiss = { closePanel() },
      modifier = Modifier.align(Alignment.BottomCenter),
    )
    FolderPanel(
      folder = openFolder?.let { id -> layout.folder(id) },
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

/**
 * Medra's groups of the widget picker. The first, Medra's own: the blocks it still draws itself that are not on the home,
 * the widgets with no app of their own ([dev.medra.app.data.MedraWidget.standalone]: the greeting, the Ask field, the
 * person's own), then [offers] (an app's template widget, still the system's snapshot). Then one group per app with
 * widgets, each widget it has that is not on the home, so an app with two shows both. Only a widget written for its app is
 * listed here, since only those are drawn live; [icons] are the apps' icons by id.
 */
internal fun medraWidgetGroups(
  layout: HomeLayout,
  offers: List<WidgetOffer>,
  widgets: dev.medra.app.data.WidgetsList?,
  icons: Map<String, String>,
  settings: HomeSettings,
  name: String,
  blockNames: Map<BlockKind, String>,
  onBlock: (BlockKind) -> Unit,
  onPiece: (dev.medra.app.data.MedraWidget) -> Unit,
  genericNames: Map<String, String> = emptyMap(),
  onGeneric: (String) -> Unit = {},
): List<WidgetGroup> {
  val placed = layout.pieces().mapTo(HashSet()) { it.key }
  val free = widgets?.widgets.orEmpty().filter { it.written && it.key !in placed }
  fun pick(w: dev.medra.app.data.MedraWidget) = PickerWidget("piece:" + w.key, w.name.ifBlank { w.appName }, w.columns, w.rows, icon = icons[w.app] ?: "layout-template") { onPiece(w) }
  val own = BlockKind.entries.filter { it.drawnByHome && it !in layout.blocks() }.map { kind ->
    val span = settings.blockSize[kind]
    PickerWidget("block:" + kind.name, blockNames[kind] ?: kind.name, span?.columns ?: layout.columns, span?.rows ?: 1, icon = blockIcon(kind)) { onBlock(kind) }
  } + GenericPieces.kinds.map { k -> PickerWidget("generic:$k", genericNames[k] ?: k, GenericPieces.size(k).first, GenericPieces.size(k).second, icon = GenericPieces.icon(k)) { onGeneric(k) } } + free.filter { it.standalone }.map(::pick) + offers.map { o -> PickerWidget(o.key, o.label, o.columns, o.rows, icon = o.icon, onPick = o.onPick) }
  val apps = free.filter { !it.standalone }.groupBy { it.app }.map { (app, ws) ->
    WidgetGroup("medra-app:$app", ws.first().appName.ifBlank { app }, ws.map(::pick), icon = icons[app] ?: "layout-grid")
  }.sortedWith(compareBy(java.text.Collator.getInstance()) { it.name })
  return listOf(WidgetGroup("medra", name, own, icon = "sparkles")) + apps
}

/** How long until the next hour starts, a moment after it so the hour has changed. */
internal fun millisToNextHour(now: LocalDateTime): Long {
  val next = now.truncatedTo(java.time.temporal.ChronoUnit.HOURS).plusHours(1)
  return java.time.Duration.between(now, next).toMillis() + 500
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
  /** Held but not moved yet, with the popup open: it becomes a move once the finger leaves the item. */
  var armed by mutableStateOf(false)
  var start = Offset.Zero
  var size = Size.Zero
  /** Set when it came from outside the pages (the drawer, the dock). */
  var outside: OutsideDrag? = null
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
  /** The pages' box in the root's coordinates. */
  var pagesBox = Rect.Zero
  val grids = HashMap<Int, GridBounds>()
  /** Each item's box in the root's coordinates, with its page. */
  val items = HashMap<String, Pair<Int, Rect>>()
  /** The zoomed-out view's buttons over each page (remove it), which its own gestures leave alone. */
  val pageButtons = HashMap<Int, Rect>()
  /** The boxes where a vertical swipe belongs to the item (a stack, the day card), not to the drawer. */
  val scrollers = HashMap<String, Rect>()

  fun itemAt(at: Offset, page: Int): Pair<String, Rect>? = items.entries.firstOrNull { it.value.first == page && it.value.second.contains(at) }?.let { it.key to it.value.second }
}

private class GridBounds(val origin: Offset, val cellW: Float, val cellH: Float)

/**
 * The zoomed-out view's own touches, looked at before the pages: a tap goes to the page tapped (the one in the middle, or
 * the one peeking at either side; the last place adds a page), and a hold picks the page up to move it, one place each
 * time it is dragged [HomeSettings.pageMoveShare] of a page's width. A swipe is left to the pages.
 */
private fun Modifier.overviewGestures(
  host: GridHost,
  pager: PagerState,
  settings: HomeSettings,
  pages: Int,
  zoom: Float,
  onTap: (Int) -> Unit,
  onReorder: (page: Int?, dx: Float) -> Unit,
  onMovePage: (from: Int, to: Int) -> Unit,
): Modifier = pointerInput(pages, zoom) {
  awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    val rootDown = down.position + host.pagesBox.topLeft
    if (host.pageButtons.values.any { it.contains(rootDown) }) return@awaitEachGesture
    // 1 the finger went up (a tap), 0 it moved away (a swipe), null it stayed (a hold).
    val outcome = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
      var result = 0
      while (true) {
        val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
        if (!c.pressed) { result = 1; break }
        if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) break
      }
      result
    }
    val width = size.width.toFloat()
    val slot = width * zoom
    when (outcome) {
      1 -> {
        val side = (width - slot) / 2
        val x = down.position.x
        val target = when {
          x < side -> pager.currentPage - 1
          x > width - side -> pager.currentPage + 1
          else -> pager.currentPage
        }.coerceIn(0, pager.pageCount - 1)
        onTap(target)
      }
      null -> {
        var page = pager.currentPage
        if (page >= pages) return@awaitEachGesture
        var dx = 0f
        onReorder(page, 0f)
        val step = slot * settings.pageMoveShare
        while (true) {
          val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
          c.consume()
          if (!c.pressed) break
          dx += c.position.x - c.previousPosition.x
          if (dx > step && page < pages - 1) { onMovePage(page, page + 1); page += 1; dx -= slot }
          else if (dx < -step && page > 0) { onMovePage(page, page - 1); page -= 1; dx += slot }
          onReorder(page, dx)
        }
        onReorder(null, 0f)
      }
      else -> Unit
    }
  }
}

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
  val widgets: dev.medra.app.data.WidgetsList?,
)

internal fun Modifier.wiped(wipe: ScreenWipe): Modifier = graphicsLayer { alpha = homeAlpha(wipe.fraction.value) }

/**
 * A page zoomed out: a hairline round it, and over it its remove button (a page with things on it asks first, since they
 * go with it). The place after the last page is a "+" that adds one.
 */
@Composable
private fun PageCard(index: Int, real: Boolean, empty: Boolean, top: Dp, width: Dp, height: Dp, shown: Float, lift: Float, host: GridHost, onRemove: () -> Unit, onAdd: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(24.dp)
  Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown; translationX = lift }) {
    Box(
      Modifier.align(Alignment.TopCenter).padding(top = top).size(width, height)
        .then(if (real) Modifier.border(1.dp, colors.outlineVariant, shape) else Modifier.background(colors.onSurface.copy(alpha = 0.06f), shape))
        .testTag(if (real) "overview-page-$index" else "overview-add"),
      contentAlignment = Alignment.Center,
    ) {
      if (!real) {
        val add = stringResource(R.string.overview_add_page)
        Box(Modifier.size(56.dp).clip(CircleShape).pressTone(CircleShape, onClick = onAdd).semantics { contentDescription = add }, contentAlignment = Alignment.Center) {
          lucide("plus")?.let { Icon(it, null, Modifier.size(28.dp), tint = colors.onSurfaceVariant) }
        }
      }
    }
    if (real) {
      val label = stringResource(R.string.overview_remove_page, index + 1)
      val holder = Modifier.align(Alignment.TopCenter).padding(top = (top - 46.dp).coerceAtLeast(0.dp))
        .onGloballyPositioned { host.pageButtons[index] = it.boundsInRoot() }
      DisposableEffect(index) { onDispose { host.pageButtons.remove(index) } }
      if (empty) {
        Box(holder.size(40.dp).clip(CircleShape).pressTone(CircleShape, onClick = onRemove).semantics { contentDescription = label }.testTag("overview-remove-$index"), contentAlignment = Alignment.Center) {
          lucide("trash-2")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
        }
      } else {
        ConfirmButton(label, stringResource(R.string.overview_remove_page_confirm), stringResource(R.string.cancel), holder.testTag("overview-remove-$index"), size = 40.dp, onConfirm = onRemove)
      }
    }
  }
}

/** The three buttons under the zoomed-out pages: an icon over its name each, as One UI's. */
@Composable
private fun OverviewButtons(shown: Float, onWallpapers: () -> Unit, onWidgets: () -> Unit, onSettings: () -> Unit, modifier: Modifier = Modifier) {
  Row(modifier.graphicsLayer { alpha = shown }.testTag("overview-buttons"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    OverviewButton("image", stringResource(R.string.overview_wallpapers), onWallpapers)
    OverviewButton("layout-grid", stringResource(R.string.overview_widgets), onWidgets)
    OverviewButton("settings", stringResource(R.string.overview_settings), onSettings)
  }
}

@Composable
private fun OverviewButton(icon: String, label: String, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Column(
    Modifier.width(96.dp).heightIn(min = 72.dp).clip(RoundedCornerShape(18.dp)).pressTone(RoundedCornerShape(18.dp), role = Role.Button, onClick = onClick)
      .semantics(mergeDescendants = true) {}.padding(vertical = 10.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Box(Modifier.size(44.dp).background(colors.surfaceContainerHigh, CircleShape), contentAlignment = Alignment.Center) {
      lucide(icon)?.let { Icon(it, null, Modifier.size(22.dp), tint = colors.onSurface) }
    }
    Text(label, style = MaterialTheme.typography.labelMedium, color = colors.onSurface, textAlign = TextAlign.Center, maxLines = 2)
  }
}

/** Select's bar at the bottom: how many are chosen, Create folder and Remove, and a way out. */
@Composable
private fun ChoosingBar(count: Int, onGroup: () -> Unit, onRemove: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(24.dp)
  Row(
    modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainer).border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), shape).padding(horizontal = 8.dp, vertical = 6.dp).testTag("choosing-bar"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    val close = stringResource(R.string.close)
    Box(Modifier.size(44.dp).clip(CircleShape).pressTone(CircleShape, onClick = onDone).semantics { contentDescription = close }, contentAlignment = Alignment.Center) {
      lucide("x")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
    }
    Text(pluralStringResource(R.plurals.chosen_count, count, count), Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleSmall)
    BarAction("folder-plus", stringResource(R.string.choosing_folder), enabled = count >= 2, onClick = onGroup)
    BarAction("circle-minus", stringResource(R.string.remove_from_home), enabled = count >= 1, onClick = onRemove)
  }
}

@Composable
private fun BarAction(icon: String, label: String, enabled: Boolean, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Column(
    Modifier.width(76.dp).clip(RoundedCornerShape(14.dp)).pressTone(RoundedCornerShape(14.dp), enabled = enabled, role = Role.Button, onClick = onClick)
      .semantics(mergeDescendants = true) {}.graphicsLayer { alpha = if (enabled) 1f else 0.4f }.padding(vertical = 6.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    lucide(icon)?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurface) }
    Text(label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2)
  }
}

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
  zoomed: Boolean,
  selected: String?,
  choosing: Set<String>?,
  drag: Drag?,
  onHeld: (Placed, Rect) -> Unit,
  onOpenFolder: (String) -> Unit,
  onEmptyHeld: () -> Unit,
) {
  val settings = env.settings
  val density = LocalDensity.current
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val pageLabel = stringResource(R.string.home_page, index + 1)
  val latestSelected by rememberUpdatedState(selected)
  val latestChoosing by rememberUpdatedState(choosing)
  BoxWithConstraints(
    Modifier.fillMaxSize().padding(horizontal = 12.dp).wiped(wipe).semantics { contentDescription = pageLabel }
      // Holding empty space zooms the pages out; a tap on it lets go of the held widget, or of choosing.
      .pointerInput(zoomed) {
        detectTapGestures(
          onLongPress = { at ->
            val root = at + host.grids[index]?.origin.orZero()
            if (!zoomed && latestChoosing == null && host.itemAt(root, index) == null) onEmptyHeld()
          },
          onTap = {
            if (latestSelected != null) env.actions.onSelect(null)
            if (latestChoosing != null) env.actions.choosing.onStop()
          },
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
          p, index, cellW, cellH, cellWpx, cellHpx, env, host,
          selected = selected == p.id,
          chosen = choosing?.let { p.id in it },
          hidden = drag?.let { !it.armed && !it.dropped && it.id == p.id } == true,
          mergeTarget = drag?.let { it.merge == p.id && it.mergeArmed } == true,
          onHeld = onHeld,
          onOpenFolder = onOpenFolder,
        )
      }
    }
  }
}

private fun Offset?.orZero(): Offset = this ?: Offset.Zero

/**
 * An item at its place: it slides when it moves and grows when it is resized, on Medra's curve. A held widget or block shows
 * a frame with a handle in the middle of each edge that resizes it cell by cell; while choosing, an icon shows whether it
 * is chosen at its corner.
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
  selected: Boolean,
  /** Null while nothing is being chosen; otherwise whether this one is. */
  chosen: Boolean?,
  hidden: Boolean,
  mergeTarget: Boolean,
  onHeld: (Placed, Rect) -> Unit,
  onOpenFolder: (String) -> Unit,
) {
  val settings = env.settings
  val actions = env.actions
  val motion = LocalMotion.current
  val density = LocalDensity.current
  val colors = MaterialTheme.colorScheme
  // The place and size a handle is showing while it is dragged, before it is let go.
  var preview by remember(p.row, p.col, p.width, p.height) { mutableStateOf(Span(p.row, p.col, p.width, p.height)) }
  // The item moves and resizes in grid cells, so only a change of its place or span slides; a cell that changes size (the
  // room the home gets) applies at once, and nothing on the home drifts while that room settles (gridSlot).
  val reflow = motion.tweenOrSnap<Float>(settings.reflowMillis, easing = MedraEase)
  val col by animateFloatAsState(preview.col.toFloat(), reflow, label = "col")
  val row by animateFloatAsState(preview.row.toFloat(), reflow, label = "row")
  val spanW by animateFloatAsState(preview.width.toFloat(), reflow, label = "width")
  val spanH by animateFloatAsState(preview.height.toFloat(), reflow, label = "height")
  val offset = with(density) { gridSlot(col, row, cellW.toPx(), cellH.toPx()) }
  val w = cellW * spanW
  val h = cellH * spanH
  val toneAlpha by animateFloatAsState(
    when { mergeTarget -> 0.16f; chosen == true -> 0.12f; else -> 0f },
    motion.tweenOrSnap(motion.pressMillis, easing = MedraEase), label = "tone",
  )
  val grow by animateFloatAsState(if (mergeTarget) 1.08f else 1f, motion.tweenOrSnap(motion.pressMillis * 2, easing = MedraEase), label = "merge")
  val box = remember { RectBox() }
  DisposableEffect(p.id) { onDispose { host.items.remove(p.id); host.scrollers.remove(p.id) } }
  val name = itemName(p.item, env.entries, env.widgets)
  val a11y = itemActions(p, settings, actions, name)
  val tone = colors.onSurface
  val choosing = chosen != null
  Box(
    Modifier.offset { offset }.size(w, h)
      .onGloballyPositioned {
        box.rect = it.boundsInRoot()
        host.items[p.id] = pageIndex to box.rect
        if (p.item is HomeItem.Stack || p.item is HomeItem.Group) host.scrollers[p.id] = box.rect else host.scrollers.remove(p.id)
      }
      .graphicsLayer {
        alpha = if (hidden) 0f else 1f
        scaleX = grow
        scaleY = grow
      }
      .semantics { customActions = a11y },
  ) {
    // An icon's tone sits behind the icon and its name only, not the whole cell.
    val toneW = if (p.item.isIcon) minOf(w, env.iconSize + 28.dp) else w
    val toneH = if (p.item.isIcon) minOf(h, env.iconSize + 20.dp + if (env.labels) 26.dp else 0.dp) else h
    Box(
      Modifier.fillMaxSize().padding(if (p.item.isIcon) 2.dp else 4.dp)
        .drawBehind {
          if (toneAlpha > 0f) {
            val tw = toneW.toPx().coerceAtMost(size.width)
            val th = toneH.toPx().coerceAtMost(size.height)
            drawRoundRect(tone.copy(alpha = toneAlpha), topLeft = Offset((size.width - tw) / 2, (size.height - th) / 2), size = Size(tw, th), cornerRadius = CornerRadius(22.dp.toPx()))
          }
        },
    ) {
      when (val item = p.item) {
        is HomeItem.App, is HomeItem.MiniApp -> {
          val entry = env.entries[item.id]
          if (entry != null) IconTile(entry, env, chosen, onClick = { if (choosing) actions.choosing.onToggle(p.id) else actions.onOpen(entry) }, onLongClick = { onHeld(p, box.rect) })
        }
        is HomeItem.Shortcut -> ShortcutTile(item, env, onClick = { if (!choosing) actions.onOpenShortcut(item, box.rect) }, onLongClick = { onHeld(p, box.rect) })
        is HomeItem.Folder -> FolderTile(item, env, onClick = { if (choosing) actions.choosing.onToggle(p.id) else onOpenFolder(item.id) }, onLongClick = { onHeld(p, box.rect) })
        is HomeItem.Widget -> Box(Modifier.fillMaxSize().holdWatch(true) { onHeld(p, box.rect) }) { HostedWidgetView(item, w - 8.dp, h - 8.dp, settings.widgets) }
        is HomeItem.Stack -> Box(Modifier.fillMaxSize().holdWatch(true) { onHeld(p, box.rect) }) { StackView(item, w - 8.dp, h - 8.dp, env.hour, settings.widgets) { actions.onShowInStack(item.id, it) } }
        // One of Medra's widgets: the one path every piece of the home is drawn by.
        is HomeItem.Piece -> Box(Modifier.fillMaxSize().holdWatch(true) { onHeld(p, box.rect) }) { PieceView(item, env.widgets?.of(item.key), settings.widgets) }
        is HomeItem.Generic -> Box(Modifier.fillMaxSize().holdWatch(true) { onHeld(p, box.rect) }) { GenericView(item, settings.widgets) { values -> actions.onUpdateGeneric(item.id, values) } }
        is HomeItem.Group -> Box(Modifier.fillMaxSize().holdWatch(true) { onHeld(p, box.rect) }) { GroupView(item, env.widgets, settings.widgets) { actions.onShowInGroup(item.id, it) } }
        is HomeItem.Block -> {
          // Text over a photo sits on glass while a photo is behind it.
          val glass = settings.photoGlass(env.look)
          val claim = remember(p.id) { HoldClaim() }
          Box(
            Modifier.fillMaxSize()
              .then(if (item.kind.drawnByHome) Modifier.photoGlass(glass, corner = 22.dp) else Modifier)
              .holdWatch(true, claim) { onHeld(p, box.rect) },
          ) {
            // A block that became a widget waits here, quietly, for the server to say which widget it is.
            if (item.kind.drawnByHome) androidx.compose.runtime.CompositionLocalProvider(LocalHoldClaim provides claim) { BlockContent(item.kind, false, env.feed, env.minis.map { it.entry() }, env.look, env.iconSize, actions.blocks) }
            else dev.medra.app.ui.feedback.Skeleton(Modifier.fillMaxSize(), shape = androidx.compose.foundation.shape.RoundedCornerShape(settings.widgets.cornerDp.dp))
          }
        }
      }
    }
    if (chosen != null && p.item.dockable && !hidden) {
      ChosenMark(chosen, Modifier.align(Alignment.TopEnd).offset(x = -maxOf((w - toneW) / 2 - 4.dp, 0.dp), y = maxOf((h - toneH) / 2 - 4.dp, 0.dp)))
    }
    if (selected && p.item.resizable && !hidden) {
      val sizes = settings.sizes(p.item)
      ResizeFrame(
        label = stringResource(R.string.resize_item, name),
        sizeDp = settings.handleDp,
        onDrag = { edge, dx, dy -> preview = edgeResized(p, edge, dx, dy, cellWpx, cellHpx, sizes, env.settings.appColumns, env.settings.pageRows) },
        onEnd = { if (preview != Span(p.row, p.col, p.width, p.height)) actions.onResizeTo(p.id, preview.row, preview.col, preview.width, preview.height) },
      )
    }
  }
}

/** Whether an icon is chosen, at its corner while choosing: a ring, filled with a check once it is. */
@Composable
private fun ChosenMark(chosen: Boolean, modifier: Modifier) {
  val colors = MaterialTheme.colorScheme
  Box(
    modifier.size(22.dp).then(if (chosen) Modifier.background(colors.primary, CircleShape) else Modifier.background(colors.surfaceContainerHighest, CircleShape).border(1.5.dp, colors.outline, CircleShape))
      .clearAndSetSemantics {},
    contentAlignment = Alignment.Center,
  ) { if (chosen) lucide("check")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onPrimary) } }
}

/** An app's icon and, unless they are off, its name under it. While choosing, it says whether it is chosen. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun IconTile(app: AppEntry, env: PageEnv, chosen: Boolean?, onClick: () -> Unit, onLongClick: () -> Unit) {
  val opens = stringResource(R.string.open_app, app.label)
  val menuLabel = stringResource(R.string.app_menu, app.label)
  // A Medra app's page grows out of its icon.
  val origin = app.mini?.let { Modifier.opensFrom(appOriginKey(it.app), 20.dp) } ?: Modifier
  Column(
    Modifier.fillMaxSize().then(origin)
      .combinedClickable(onClickLabel = if (chosen != null) null else opens, onClick = onClick, onLongClickLabel = menuLabel, onLongClick = onLongClick)
      .semantics(mergeDescendants = true) { contentDescription = app.label; if (chosen != null) selected = chosen },
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    AppIconImage(app, Modifier, env.iconSize, env.look.iconStyle, env.look.tint)
    if (env.labels) FadingText(app.label, Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp), MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
  }
}

/** One of an app's shortcuts pinned on the home: its own picture (the app's icon until it is read) and its name. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortcutTile(item: HomeItem.Shortcut, env: PageEnv, onClick: () -> Unit, onLongClick: () -> Unit) {
  val context = LocalContext.current
  val px = env.settings.shortcutIconPx
  val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, item.id) {
    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { AppShortcuts.image(context, item.packageName, item.shortcutId, px) }
  }
  val app = env.entries[item.packageName]
  Column(
    Modifier.fillMaxSize().combinedClickable(onClickLabel = item.label, onClick = onClick, onLongClick = onLongClick).semantics(mergeDescendants = true) { contentDescription = item.label },
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    val picture = image
    when {
      picture != null -> Image(picture, null, Modifier.size(env.iconSize))
      app != null -> AppIconImage(app, Modifier, env.iconSize, env.look.iconStyle, env.look.tint)
      else -> Box(Modifier.size(env.iconSize).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(env.iconSize * 0.28f)))
    }
    if (env.labels) FadingText(item.label, Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp), MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
  }
}

/** A folder: a tile of the icon's size holding its first four apps, small, and its name under it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderTile(folder: HomeItem.Folder, env: PageEnv, onClick: () -> Unit, onLongClick: () -> Unit) {
  FolderFace(folder, env.entries, env.iconSize, env.look, env.labels, Modifier.fillMaxSize().combinedClickable(onClickLabel = folder.name, onClick = onClick, onLongClick = onLongClick))
}

/** How a folder looks, on a page or in the dock: its first four apps small on a tile, and its name under it. */
@Composable
internal fun FolderFace(folder: HomeItem.Folder, entries: Map<String, AppEntry>, size: Dp, look: HomeLook, labels: Boolean, modifier: Modifier) {
  val colors = MaterialTheme.colorScheme
  val name = folder.name.ifBlank { stringResource(R.string.folder) }
  val label = pluralStringResource(R.plurals.folder_of, folder.apps.size, name, folder.apps.size)
  val paint = iconPaint(look.iconStyle, look.tint)
  Column(
    modifier.semantics(mergeDescendants = true) { contentDescription = label },
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Box(Modifier.size(size).background(paint?.tile ?: colors.surfaceVariant, RoundedCornerShape(size * 0.28f)).padding(size * 0.12f)) {
      val mini = (size - size * 0.24f - 4.dp) / 2
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        folder.apps.take(4).chunked(2).forEach { row ->
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            row.forEach { app -> entries[app.id]?.let { AppIconImage(it, Modifier, mini, look.iconStyle, look.tint) } ?: Spacer(Modifier.size(mini)) }
          }
        }
      }
    }
    if (labels) FadingText(name, Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp), MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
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
    val entry = entries[d.id] ?: d.outside?.entry
    val folder = d.item as? HomeItem.Folder
    when {
      entry != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
        AppIconImage(entry, Modifier, iconSize, look.iconStyle, look.tint)
        if (labels) FadingText(entry.label, Modifier.padding(top = 6.dp), MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
      }
      folder != null -> FolderFace(folder, entries, iconSize, look, labels, Modifier)
      else -> Box(
        Modifier.fillMaxSize().padding(4.dp).background(colors.surfaceVariant, RoundedCornerShape(22.dp)).border(1.dp, colors.outlineVariant, RoundedCornerShape(22.dp)),
        contentAlignment = Alignment.Center,
      ) {
        Text(itemName(d.item, entries), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
      }
    }
  }
}

/** The name of an item, for its popup, TalkBack and the item being moved. */
@Composable
private fun itemName(item: HomeItem, entries: Map<String, AppEntry>, widgets: dev.medra.app.data.WidgetsList? = null): String = when (item) {
  is HomeItem.App, is HomeItem.MiniApp -> entries[item.id]?.label ?: ""
  is HomeItem.Shortcut -> item.label
  is HomeItem.Folder -> item.name.ifBlank { stringResource(R.string.folder) }
  is HomeItem.Widget -> stringResource(R.string.widget_label)
  is HomeItem.Stack -> stringResource(R.string.widget_stack)
  is HomeItem.Block -> stringResource(blockName(item.kind))
  is HomeItem.Piece -> widgets?.of(item.key)?.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.widget_label)
  is HomeItem.Generic -> stringResource(GenericPieces.name(item.kind))
  is HomeItem.Group -> stringResource(R.string.piece_group)
}

/** TalkBack's actions on an item: move it a cell each way, make it bigger or smaller, take it off. */
@Composable
private fun itemActions(p: Placed, settings: HomeSettings, actions: HomeActions, name: String): List<CustomAccessibilityAction> {
  val up = stringResource(R.string.move_up)
  val down = stringResource(R.string.move_down)
  val left = stringResource(R.string.move_left)
  val right = stringResource(R.string.move_right)
  val wider = stringResource(R.string.make_wider)
  val narrower = stringResource(R.string.make_narrower)
  val taller = stringResource(R.string.make_taller)
  val shorter = stringResource(R.string.make_shorter)
  val remove = stringResource(R.string.remove_item_from_home, name)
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

/** A box on screen kept for later, outside of composition state. */
internal class RectBox {
  var rect = Rect.Zero
}

/**
 * The frame round a held widget or block, as on One UI: a line round it in the strong tone and a handle in the middle of
 * each edge. Dragging a handle moves that edge cell by cell; the opposite edge stays.
 */
@Composable
private fun ResizeFrame(label: String, sizeDp: Int, onDrag: (ResizeEdge, Float, Float) -> Unit, onEnd: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val line = colors.primary
  Box(
    Modifier.fillMaxSize().padding(2.dp).drawBehind {
      val stroke = 2.dp.toPx()
      drawRoundRect(line, topLeft = Offset(stroke / 2, stroke / 2), size = Size(size.width - stroke, size.height - stroke), cornerRadius = CornerRadius(22.dp.toPx()), style = Stroke(stroke))
    }.testTag("resize-frame"),
  )
  Box(Modifier.fillMaxSize()) {
    for (edge in ResizeEdge.entries) {
      val align = when (edge) {
        ResizeEdge.Left -> Alignment.CenterStart
        ResizeEdge.Top -> Alignment.TopCenter
        ResizeEdge.Right -> Alignment.CenterEnd
        ResizeEdge.Bottom -> Alignment.BottomCenter
      }
      val half = (sizeDp / 2).dp
      val shift = when (edge) {
        ResizeEdge.Left -> Modifier.offset(x = -half + 2.dp)
        ResizeEdge.Top -> Modifier.offset(y = -half + 2.dp)
        ResizeEdge.Right -> Modifier.offset(x = half - 2.dp)
        ResizeEdge.Bottom -> Modifier.offset(y = half - 2.dp)
      }
      var dx by remember { mutableFloatStateOf(0f) }
      var dy by remember { mutableFloatStateOf(0f) }
      Box(
        Modifier.align(align).then(shift).size(sizeDp.dp)
          .pointerInput(edge) {
            detectDragGestures(onDragStart = { dx = 0f; dy = 0f }, onDragEnd = onEnd, onDragCancel = onEnd) { change, amount ->
              change.consume()
              dx += amount.x
              dy += amount.y
              onDrag(edge, dx, dy)
            }
          }
          .semantics { contentDescription = label; role = Role.Button }
          .testTag("resize-" + edge.name.lowercase()),
        contentAlignment = Alignment.Center,
      ) {
        Box(Modifier.size(14.dp).background(colors.surface, CircleShape).border(2.dp, line, CircleShape))
      }
    }
  }
}

/** The dots under the pages: one for each, the one the person is on strongest. */
@Composable
private fun PageDots(state: PagerState, medraDot: Boolean, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val label = stringResource(R.string.page_of, state.currentPage + 1, state.pageCount)
  Row(modifier.clearAndSetSemantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    // The Medra page, left of the first, is a hollow dot, as One UI marks its own page there.
    if (medraDot) Box(Modifier.size(7.dp).graphicsLayer { alpha = 0.5f }.border(1.5.dp, colors.onSurfaceVariant, CircleShape).testTag("medra-page-dot"))
    repeat(state.pageCount) { i ->
      val on by animateFloatAsState(if (i == state.currentPage) 1f else 0f, tweenSoft(), label = "dot")
      Box(Modifier.size(6.dp).graphicsLayer { alpha = 0.28f + 0.62f * on; scaleX = 1f + 0.35f * on; scaleY = 1f + 0.35f * on }.background(colors.onSurfaceVariant, CircleShape))
    }
  }
}

@Composable
private fun tweenSoft() = LocalMotion.current.tweenOrSnap<Float>(LocalMotion.current.pressMillis * 2, easing = MedraEase)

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
