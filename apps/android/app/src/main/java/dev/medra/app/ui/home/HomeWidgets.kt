package dev.medra.app.ui.home

import android.appwidget.AppWidgetProviderInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.medra.app.R
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import dev.medra.app.settings.WidgetSettings
import dev.medra.app.ui.apps.AppWidgetLive
import dev.medra.app.widgets.MedraWidgetHost
import dev.medra.app.widgets.MedraWidgets
import dev.medra.app.widgets.WidgetData
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One of Medra's own widgets in the widget picker, at the size it goes on at. [key] tells it apart from the others: two apps
 * an agent made can share a name, so the label cannot.
 */
class WidgetOffer(val key: String, val label: String, val icon: String, val columns: Int = 4, val rows: Int = 1, val onPick: () -> Unit)

/** Whether the finger now down landed on a piece that answers a hold itself, so the item round it does not open its menu. */
class HoldClaim {
  var claimed = false
}

/** The claim of the item being drawn, for the pieces inside it. Null outside an item that watches for holds. */
internal val LocalHoldClaim = staticCompositionLocalOf<HoldClaim?> { null }

/** Marks a touch that starts here as this piece's own hold, for as long as the finger stays down. Takes no events. */
internal fun Modifier.claimHold(claim: HoldClaim?): Modifier = if (claim == null) this else pointerInput(claim) {
  awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    claim.claimed = true
    try {
      do { val event = awaitPointerEvent(PointerEventPass.Final) } while (event.changes.any { it.pressed })
    } finally {
      claim.claimed = false
    }
  }
}

/**
 * Watches the touches on a widget before the widget does, and takes none of them, so the widget still gets its taps: a
 * finger that stays put for the long-press time is a hold. One that moves (a page swipe, the drawer pulled up) or lifts first is not.
 */
internal fun Modifier.holdWatch(enabled: Boolean, claim: HoldClaim? = null, onHeld: () -> Unit): Modifier = pointerInput(enabled, claim) {
  if (!enabled) return@pointerInput
  awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    val slop = viewConfiguration.touchSlop
    val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
      while (true) {
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
        if (!change.pressed || change.isConsumed || (change.position - down.position).getDistance() > slop) break
      }
      true
    }
    // A piece inside that has a hold of its own (an agent's avatar says what it is doing) keeps this touch.
    if (ended == null && claim?.claimed == true) return@awaitEachGesture
    if (ended == null) {
      onHeld()
      // Held, the touch is the home's now: the rest of it is taken, so the widget is told it was cancelled and does not
      // take the lift as a tap (which would open its app under the menu).
      while (true) {
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
        change.consume()
        if (!change.pressed) break
      }
    }
  }
}

/** How a widget on Medra's home is drawn: live from a Medra app's widget program, or by the system's host view. */
sealed interface WidgetDrawing {
  data class Live(val app: String) : WidgetDrawing

  data object Hosted : WidgetDrawing
}

/**
 * The one rule for every kind of widget on Medra's home: an app's widget of Medra ([provider] is [appProvider]) that
 * knows its app (placed with it, or [mapped] when it was configured) is drawn live while [WidgetSettings.liveOnHome] is
 * on; the Ask and day widgets, other apps' widgets and an app widget with no app yet are the system's host view.
 */
fun widgetDrawing(provider: String, app: String?, mapped: String?, appProvider: String, settings: WidgetSettings): WidgetDrawing {
  val id = (app ?: mapped)?.takeIf { it.isNotBlank() }
  return if (settings.liveOnHome && provider == appProvider && id != null) WidgetDrawing.Live(id) else WidgetDrawing.Hosted
}

/**
 * A widget on Medra's home in the room it has ([width] by [height]): an app's widget drawn live from its program
 * ([widgetDrawing]), anything else by the system's host view.
 */
@Composable
internal fun HostedWidgetView(widget: HomeItem.Widget, width: Dp, height: Dp, settings: WidgetSettings, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val version by WidgetData.version.collectAsState()
  val drawing = remember(widget, settings.liveOnHome, version) {
    widgetDrawing(widget.provider, widget.app, WidgetData.appFor(context, widget.widgetId), MedraWidgets.app(context).flattenToString(), settings)
  }
  when (drawing) {
    is WidgetDrawing.Live -> Box(modifier.fillMaxSize()) {
      AppWidgetLive(drawing.app, widget.widgetId.toString(), settings) { SystemWidgetView(widget, width, height) }
    }
    WidgetDrawing.Hosted -> SystemWidgetView(widget, width, height, modifier)
  }
}

/**
 * One of Medra's widgets on the home ([HomeItem.Piece]), drawn live from its own program by the same engine as an app's
 * widget: with no background when [row] says so (the greeting is words over the wallpaper), and a tap that does what its
 * `tap` says ([pieceTap]). [row] is null until the server's list is read, and the widget draws as an app's widget does
 * meanwhile. One the server cannot draw (gone, nothing written) holds its place empty.
 */
@Composable
internal fun PieceView(piece: HomeItem.Piece, row: dev.medra.app.data.MedraWidget?, settings: WidgetSettings) {
  val opener = LocalOpener.current
  val request = pieceTap(row?.tap, piece.app, row?.standalone ?: false)
  val tap: (() -> Unit)? = if (request != null && opener != null) ({ opener(request) }) else null
  AppWidgetLive(piece.app, piece.id, settings, piece.widget, background = row?.background ?: true, tap = tap, waitWhenUnreachable = true) { Box(Modifier.fillMaxSize()) }
}

/** A widget drawn by the system's host view, told the room it has ([width] by [height]) so it lays itself out for it. */
@Composable
private fun SystemWidgetView(widget: HomeItem.Widget, width: Dp, height: Dp, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val view = remember(widget.widgetId) { MedraWidgetHost.createView(context, widget.widgetId) }
  if (view == null) {
    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(24.dp)))
    return
  }
  val wDp = width.value
  val hDp = height.value
  dev.medra.app.ui.render.HostedView(view, modifier.fillMaxSize().clip(RoundedCornerShape(24.dp))) { MedraWidgetHost.size(it, wDp, hDp) }
}

/**
 * Several widgets in one place. A swipe up or down shows the next one, and dots at the side say which; with rotate on, the
 * one shown follows the hour of the day. [onShown] keeps the one the person swiped to.
 */
@Composable
internal fun StackView(stack: HomeItem.Stack, width: Dp, height: Dp, hour: Int, settings: WidgetSettings, onShown: (Int) -> Unit) {
  val count = stack.widgets.size.coerceAtLeast(1)
  val start = stack.shown(hour)
  val state = rememberPagerState(initialPage = start) { count }
  val shown by rememberUpdatedState(onShown)
  LaunchedEffect(stack.key, stack.rotate, hour) { if (stack.rotate && state.currentPage != start) state.scrollToPage(start) }
  LaunchedEffect(state) { snapshotFlow { state.settledPage }.distinctUntilChanged().drop(1).collect { shown(it) } }
  val colors = MaterialTheme.colorScheme
  Box(Modifier.fillMaxSize()) {
    VerticalPager(state, Modifier.fillMaxSize(), key = { stack.widgets.getOrNull(it)?.widgetId ?: it }) { i ->
      stack.widgets.getOrNull(i)?.let { HostedWidgetView(it, width - 14.dp, height, settings) }
    }
    Column(Modifier.align(Alignment.CenterEnd).padding(end = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      repeat(count) { i ->
        Box(Modifier.size(5.dp).graphicsLayer { alpha = if (i == state.currentPage) 0.9f else 0.3f }.background(colors.onSurfaceVariant, CircleShape))
      }
    }
  }
}

/** A group of pieces: one shows, a swipe up or down changes it, and the dots say how many there are. */
@Composable
internal fun GroupView(group: HomeItem.Group, widgets: dev.medra.app.data.WidgetsList?, settings: WidgetSettings, onShown: (Int) -> Unit) {
  val count = group.pieces.size.coerceAtLeast(1)
  val state = rememberPagerState(initialPage = group.current.coerceIn(0, count - 1)) { count }
  val shown by rememberUpdatedState(onShown)
  LaunchedEffect(state) { snapshotFlow { state.settledPage }.distinctUntilChanged().drop(1).collect { shown(it) } }
  val colors = MaterialTheme.colorScheme
  Box(Modifier.fillMaxSize()) {
    VerticalPager(state, Modifier.fillMaxSize(), key = { group.pieces.getOrNull(it)?.id ?: it }) { i ->
      when (val piece = group.pieces.getOrNull(i)) {
        is HomeItem.Generic -> GenericView(piece, settings)
        is HomeItem.Piece -> PieceView(piece, widgets?.of(piece.key), settings)
        else -> Box(Modifier.fillMaxSize())
      }
    }
    Column(Modifier.align(Alignment.CenterEnd).padding(end = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      repeat(count) { i ->
        Box(Modifier.size(5.dp).graphicsLayer { alpha = if (i == state.currentPage) 0.9f else 0.3f }.background(colors.onSurfaceVariant, CircleShape))
      }
    }
  }
}

/**
 * A placed widget's own settings screen, opened again ("Ajustes del widget" in its popup), or null when it has none: only a
 * widget that says it can be set again (Android 9's reconfigurable widgets) offers it, as on One UI.
 */
internal fun widgetSettingsOf(context: android.content.Context, widget: HomeItem.Widget): (() -> Unit)? {
  if (android.os.Build.VERSION.SDK_INT < 28) return null
  val info = runCatching { dev.medra.app.widgets.MedraWidgetHost.manager(context).getAppWidgetInfo(widget.widgetId) }.getOrNull() ?: return null
  if (info.configure == null || info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE == 0) return null
  val activity = context as? android.app.Activity ?: return null
  return {
    runCatching {
      dev.medra.app.widgets.MedraWidgetHost.host(context)
        .startAppWidgetConfigureActivityForResult(activity, widget.widgetId, 0, dev.medra.app.widgets.MedraWidgetHost.CONFIGURE_REQUEST, null)
    }
  }
}
