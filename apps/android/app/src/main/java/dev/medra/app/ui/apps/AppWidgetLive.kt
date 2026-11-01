package dev.medra.app.ui.apps

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.settings.WidgetSettings
import dev.medra.app.settings.WidgetLoading
import dev.medra.app.ui.feedback.Skeleton
import dev.medra.app.ui.home.ScreenPictures
import dev.medra.app.ui.home.findActivity
import dev.medra.app.ui.motion.MedraEase
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import dev.medra.app.ui.chat.ScreenIn
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.Stagger
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.sandbox.PieceSandbox
import dev.medra.app.ui.render.sandbox.SandboxBackdrop
import dev.medra.app.ui.render.sandbox.backgroundOf
import dev.medra.app.ui.render.sandbox.wholeScreenPart
import kotlinx.coroutines.flow.filter

/** What stands in the widget's place until its live drawing is there: its last picture, a soft skeleton, or the system's snapshot. */
enum class WidgetStandIn { Picture, Skeleton, Snapshot }

/**
 * The one rule for a live widget's look while it loads (docs/DECISIONS.md, "Talking to Medra from anywhere stays on the
 * screen"): a widget that has shown before ([hasPicture]) follows [WidgetSettings.updating], one that never has
 * [WidgetSettings.firstLoad]; keeping the last picture with none kept is the skeleton.
 */
fun widgetStandIn(hasPicture: Boolean, settings: WidgetSettings): WidgetStandIn =
  when (if (hasPicture) settings.updating else settings.firstLoad) {
    WidgetLoading.KeepLast -> if (hasPicture) WidgetStandIn.Picture else WidgetStandIn.Skeleton
    WidgetLoading.Skeleton -> WidgetStandIn.Skeleton
    WidgetLoading.Snapshot -> WidgetStandIn.Snapshot
  }

/** How a live widget comes in over its stand-in: faded in, held as the same picture and put away at once, or with none at all. */
enum class WidgetEntry { Fade, Hold, None }

/**
 * The one rule for how a live widget comes in. The first time it is drawn it fades in over its stand-in. A widget that has
 * shown before and comes back (the home recomposed, a page scrolled back to) has the same content, so nothing fades: the
 * picture it kept, which looks the same, is put away at once ([Hold]) and any other stand-in is not drawn at all ([None]).
 */
fun widgetEntry(shownBefore: Boolean, standIn: WidgetStandIn): WidgetEntry = when {
  !shownBefore -> WidgetEntry.Fade
  standIn == WidgetStandIn.Picture -> WidgetEntry.Hold
  else -> WidgetEntry.None
}

/** The tap an app's widget has when nobody says otherwise: it opens its app, as the snapshot widget does. */
val DefaultTap: () -> Unit = {}

/**
 * An app's widget on Medra's home, drawn live from its widget program by the same engine as the app's page: the same
 * view model reads and presses it, the same pieces and free-form parts draw it, so a widget can hold pictures, type and
 * taps as the app does. It fills the room the grid gives it ([key] tells one placed widget from another). A tap on
 * nothing that reacts opens the app, as the snapshot widget does. While it is read, a quiet stand-in in its own shape
 * holds its place ([widgetStandIn]): its last picture, kept from the window once it had settled, or a soft skeleton the
 * first time; the live drawing comes into focus over it. [fallback] is the system's snapshot: for an app with no widget
 * program, one that is gone, a first read that failed with nothing kept, and when the settings ask for it. [widget] is
 * which of the app's widgets it draws, [background] false draws it straight over the wallpaper, and [tap] is what a tap on
 * nothing that reacts does ([DefaultTap] opens the app; null does nothing). A read that failed is tried again, more and
 * more slowly ([WidgetSettings.retryMillis]); with [waitWhenUnreachable] (Medra's own widgets, which have no snapshot) the
 * stand-in holds the place meanwhile instead of [fallback].
 */
@Composable
fun AppWidgetLive(app: String, key: String, settings: WidgetSettings, widget: String = "main", background: Boolean = true, tap: (() -> Unit)? = DefaultTap, waitWhenUnreachable: Boolean = false, fallback: @Composable () -> Unit) {
  val context = LocalContext.current
  val look = LocalAppsSettings.current
  val viewModel: AppViewModel = viewModel(key = "home-widget-$key-$app-$widget") { AppViewModel.widget(context.applicationContext, app, look, widget) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  // Read again whenever the home comes to the front, and when the app changes anywhere on the phone.
  LifecycleStartEffect(viewModel) {
    viewModel.load()
    onStopOrDispose { }
  }
  LaunchedEffect(viewModel) { AppChanges.changes.filter { it.id == app }.collect { viewModel.load() } }
  val pictureKey = "widget:$key"
  LaunchedEffect(pictureKey) { ScreenPictures.load(context, listOf(pictureKey)) }
  val pictures by ScreenPictures.shown.collectAsStateWithLifecycle()
  val picture = pictures[pictureKey]
  val detail = state.detail
  val piece = state.screen?.piece
  val ready = detail != null && piece != null && !state.gone
  val standIn = widgetStandIn(picture != null, settings)
  val noProgram = detail != null && piece == null && !state.loading
  LaunchedEffect(viewModel, state.unreachable) {
    if (!state.unreachable) return@LaunchedEffect
    var wait = settings.retryMillis.coerceAtLeast(500).toLong()
    while (true) {
      delay(wait)
      viewModel.load()
      wait = (wait * 2).coerceAtMost(settings.retryMaxMillis.toLong().coerceAtLeast(wait))
    }
  }
  if (!ready && (state.gone || noProgram || standIn == WidgetStandIn.Snapshot || (state.unreachable && picture == null && !waitWhenUnreachable))) {
    fallback()
    return
  }
  val motion = LocalMotion.current
  val shape = RoundedCornerShape(settings.cornerDp.dp)
  val activity = context.findActivity()
  var bounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
  // The live drawing shows once it has had a moment to paint, so a part's first frame never flashes.
  val entry = remember(viewModel) { widgetEntry(viewModel.widgetShown, standIn) }
  var revealed by remember(viewModel) { mutableStateOf(entry == WidgetEntry.None && ready) }
  LaunchedEffect(ready) {
    if (!ready) { revealed = false; viewModel.widgetShown = false; return@LaunchedEffect }
    if (revealed) { viewModel.widgetShown = true; return@LaunchedEffect }
    delay(if (motion.reduced) 0L else settings.revealAfterMillis.toLong())
    revealed = true
    viewModel.widgetShown = true
  }
  // Settled, the widget's look is kept, so the next time it loads it is there at once.
  LaunchedEffect(ready, piece, bounds?.size) {
    val area = bounds ?: return@LaunchedEffect
    if (!ready || activity == null) return@LaunchedEffect
    delay(settings.pictureSettleMillis.toLong())
    val rect = android.graphics.Rect(area.left.roundToInt(), area.top.roundToInt(), area.right.roundToInt(), area.bottom.roundToInt())
    ScreenPictures.copy(activity, pictureKey, rect, 1f, 85)
  }
  Box(Modifier.fillMaxSize().clip(shape).then(if (background) Modifier.background(MaterialTheme.colorScheme.surfaceContainer) else Modifier).onGloballyPositioned { bounds = it.boundsInWindow() }) {
    if (ready) LiveWidget(app, viewModel, detail!!, piece!!, state.screen?.live, settings, shape, tap, background)
    val shown by animateFloatAsState(if (revealed) 0f else 1f, if (motion.reduced || entry != WidgetEntry.Fade) snap() else tween(motion.openMillis, easing = MedraEase), label = "stand-in")
    if (shown > 0f && entry != WidgetEntry.None) {
      Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown }.testTag("widget-stand-in")) {
        val kept = picture
        if (standIn == WidgetStandIn.Picture && kept != null) Image(kept, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Skeleton(Modifier.fillMaxSize(), shape = shape)
      }
    }
  }
}

@Composable
private fun LiveWidget(app: String, viewModel: AppViewModel, detail: dev.medra.app.data.MedraAppDetail, piece: dev.medra.app.contract.Piece, live: dev.medra.app.data.LiveHandle?, settings: WidgetSettings, shape: RoundedCornerShape, tap: (() -> Unit)?, background: Boolean) {
  val context = LocalContext.current
  // The part hears its widget's look with its context, so a new background changes it in place, never making it again.
  val host = remember(detail, background) { appSandboxHost(detail, viewModel, widgetContext(background)) }
  val motion = LocalMotion.current
  val stagger = remember { Stagger(motion.staggerMillis) }
  val open: (() -> Unit)? = if (tap === DefaultTap) ({ AppLaunch.open(context, app, reduced = motion.reduced) }) else tap
  val whole = wholeScreenPart(piece)
  val backdrop = backgroundOf(piece)
  Box(Modifier.fillMaxSize().then(if (open != null) Modifier.pressTone(shape, onClick = open) else Modifier)) {
    ProvideAppScreen(live, host, back = false, tap = viewModel::tap, hoisted = backdrop != null) {
      if (backdrop != null) SandboxBackdrop(backdrop)
      if (whole != null) {
        PieceSandbox(whole, fill = true, ownsGestures = false, onPlainTap = open)
      } else {
        Box(Modifier.fillMaxSize().padding(settings.livePaddingDp.dp)) { ScreenIn(piece, animate = false, stagger = stagger) }
      }
    }
  }
}

/** What a widget's part is told of how it sits on the home: `widget.background`, whether it has a background (the weather
 * draws its sky then, and words over the wallpaper without). */
internal fun widgetContext(background: Boolean): kotlinx.serialization.json.JsonObject =
  kotlinx.serialization.json.JsonObject(mapOf("widget" to kotlinx.serialization.json.JsonObject(mapOf("background" to kotlinx.serialization.json.JsonPrimitive(background)))))
