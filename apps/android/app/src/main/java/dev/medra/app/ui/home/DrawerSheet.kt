package dev.medra.app.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.medra.app.settings.DrawerSettings
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.LocalOpenMotion
import dev.medra.app.ui.motion.MedraEase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** The arithmetic of the drawer's sheet, apart from Compose so it can be tested. Progress is 0 closed and 1 open; y grows downwards. */
object DrawerDrag {
  /** The initial slope of Medra's curve, cubic-bezier(0.32, 0.72, 0, 1): how much faster than linear it leaves. */
  const val CURVE_START_SLOPE = 0.72f / 0.32f

  /**
   * The speed to settle with when the finger lets go. The tracker's reading is used when it has one; a flick so short that the
   * tracker had too few points to read (it says 0) is measured as its whole travel, [travelY] in [elapsedMillis], when that
   * took under [quickMillis].
   */
  fun releaseVelocity(tracked: Float, travelY: Float, elapsedMillis: Long, quickMillis: Long = 300): Float =
    when {
      tracked != 0f -> tracked
      elapsedMillis in 1 until quickMillis -> travelY / elapsedMillis * 1000f
      else -> 0f
    }

  /** Where the sheet is after the finger moved [deltaY] pixels on a sheet [height] tall. */
  fun progressAfter(progress: Float, deltaY: Float, height: Float): Float =
    if (height <= 0f) progress else (progress - deltaY / height).coerceIn(0f, 1f)

  /**
   * Whether the sheet settles open when the finger lets go at [progress] moving at [velocityY] pixels a second. A flick past
   * [flingVelocity] goes its way; otherwise it stays where it was ([wasOpen]) unless it was pulled more than [threshold] of
   * the way from there.
   */
  fun settlesOpen(progress: Float, velocityY: Float, flingVelocity: Float, threshold: Float, wasOpen: Boolean): Boolean =
    when {
      velocityY <= -flingVelocity -> true
      velocityY >= flingVelocity -> false
      wasOpen -> progress > 1f - threshold
      else -> progress > threshold
    }

  /**
   * How long the sheet takes to travel from [from] to [to]. A whole trip takes [fullMillis] and a part of it its share; a
   * finger still moving the same way at [velocityY] shortens it, so the sheet leaves at the speed it was let go at (the curve
   * starts [CURVE_START_SLOPE] times faster than linear). Never under [minMillis] unless there is nothing to travel.
   */
  fun settleMillis(from: Float, to: Float, velocityY: Float, height: Float, fullMillis: Int, minMillis: Int): Int {
    val distance = abs(to - from)
    if (distance <= 0f || fullMillis <= 0) return 0
    val share = (fullMillis * distance).roundToInt()
    // Up (negative y) opens: the finger helps only when it moves where the sheet is going.
    val along = if (to > from) -velocityY else velocityY
    if (along <= 0f || height <= 0f) return share.coerceAtLeast(minOf(minMillis, fullMillis))
    val matched = (CURVE_START_SLOPE * distance * height / along * 1000f).roundToInt()
    return minOf(share, matched).coerceAtLeast(minOf(minMillis, share))
  }
}

/**
 * The drawer as a sheet that comes up from the bottom: the finger moves it directly, and letting go settles it open or closed
 * on Medra's curve, at the speed the finger left it. With less motion it snaps.
 */
@Stable
class DrawerSheetState internal constructor(private val scope: CoroutineScope, initiallyOpen: Boolean) {
  private val anim = Animatable(if (initiallyOpen) 1f else 0f)
  private var job: Job? = null
  private var dragValue by mutableFloatStateOf(0f)
  private var wasOpen = initiallyOpen

  /** Where the sheet is going, or is: what Back, the scrim and the bar act on. */
  var isOpen by mutableStateOf(initiallyOpen)
    private set

  /** A finger is moving the sheet now. */
  var dragging by mutableStateOf(false)
    private set

  /** The sheet's height in pixels, which a drag is measured against. */
  var heightPx by mutableFloatStateOf(0f)
  internal var settings = DrawerSettings()
  internal var reduced = false
  internal var density = 1f

  /** 0 closed, 1 open. Read it while drawing. */
  val progress: Float get() = if (dragging) dragValue else anim.value

  /** Whether anything of the sheet is on screen. */
  val visible by derivedStateOf { isOpen || dragging || anim.value > 0f }

  /**
   * Asks the drawer's search to open with the focus and the keyboard: a new number each time the sheet settles open from
   * closed, whatever opened it (the All apps button, a swipe up on the home or the dock, a link, the home line inside an
   * app), when [DrawerSettings.searchOnOpen] says so. One place, so every way in opens the drawer the same.
   */
  var searchRequest by mutableIntStateOf(0)
    private set

  /** Opens the drawer, as the All apps button, a link or an app's home line do. */
  fun open() = settle(true, 0f)

  fun close() = settle(false, 0f)

  /** The finger moved the sheet [deltaY] pixels (down is positive). */
  fun drag(deltaY: Float) {
    if (!dragging) {
      job?.cancel()
      wasOpen = isOpen
      dragValue = anim.value
      dragging = true
    }
    dragValue = DrawerDrag.progressAfter(dragValue, deltaY, heightPx)
  }

  /** The finger let go, moving at [velocityY] pixels a second. */
  fun release(velocityY: Float) {
    if (!dragging) return
    val s = settings
    settle(DrawerDrag.settlesOpen(dragValue, velocityY, s.flingDpPerSecond * density, s.openFraction, wasOpen), velocityY)
  }

  private fun settle(open: Boolean, velocityY: Float) {
    // Opening from closed asks for the search, so a swipe opens the drawer exactly as the button does.
    if (open && !isOpen && settings.searchOnOpen) searchRequest++
    isOpen = open
    val from = progress
    val target = if (open) 1f else 0f
    job?.cancel()
    // Started at once, so the frame after the finger lets go draws the sheet where the finger left it.
    job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
      anim.snapTo(from)
      dragging = false
      val full = if (open) settings.openMillis else settings.closeMillis
      val millis = if (reduced) 0 else DrawerDrag.settleMillis(from, target, velocityY, heightPx, full, settings.minSettleMillis)
      if (millis <= 0) anim.snapTo(target) else anim.animateTo(target, tween(millis, easing = MedraEase))
    }
  }
}

@Composable
fun rememberDrawerSheet(settings: DrawerSettings): DrawerSheetState {
  val scope = rememberCoroutineScope()
  var saved by rememberSaveable { mutableStateOf(false) }
  val state = remember { DrawerSheetState(scope, saved) }
  state.settings = settings
  state.reduced = LocalMotion.current.reduced
  state.density = LocalDensity.current.density
  LaunchedEffect(state) { snapshotFlow { state.isOpen }.collect { saved = it } }
  return state
}

/**
 * Where the drawer lives: a scrim that darkens with the sheet and closes it on a tap, and the sheet itself, which slides up
 * from the bottom of this box. Nothing is drawn, and nothing takes a touch, while it is closed.
 */
@Composable
fun DrawerSheet(state: DrawerSheetState, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  val look = LocalOpenMotion.current
  val scrim = MaterialTheme.colorScheme.scrim
  val container = MaterialTheme.colorScheme.background
  BackHandler(enabled = state.isOpen) { state.close() }
  // Clipped, so the sheet comes up from behind the edge it stands on (the top of Medra's bar), never over the bar.
  Box(modifier.fillMaxSize().clipToBounds().onSizeChanged { state.heightPx = it.height.toFloat() }) {
    if (state.visible) {
      Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = state.progress }.background(scrim.copy(alpha = state.settingsScrim()))
          .pointerInput(state) { awaitEachGesture { awaitFirstDown(pass = PointerEventPass.Initial).consume(); state.close() } },
      )
      Box(
        Modifier.fillMaxSize().padding(top = look.topGap).graphicsLayer { translationY = (1f - state.progress) * size.height }
          .background(container, RoundedCornerShape(topStart = look.topCorner, topEnd = look.topCorner)),
      ) { content() }
    }
  }
}

private fun DrawerSheetState.settingsScrim(): Float = settings.scrim.coerceIn(0f, 1f)

/**
 * Lets a swipe up on the home pull the drawer with the finger. It watches every gesture from above (so the pages, the icons
 * and the Today page's scroll keep theirs) and takes one only when it starts where [startsAt] allows, [enabled] still says
 * yes, and the finger has gone up past [slopDp] more than sideways. From then on the moves are the sheet's.
 */
fun Modifier.drawerPull(state: DrawerSheetState, slopDp: Float = 12f, enabled: () -> Boolean, startsAt: (Offset) -> Boolean): Modifier =
  pointerInput(state) {
    val slop = slopDp.dp.toPx()
    awaitEachGesture {
      val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
      if (!enabled() || !startsAt(down.position)) return@awaitEachGesture
      val tracker = VelocityTracker()
      tracker.addPosition(down.uptimeMillis, down.position)
      var total = Offset.Zero
      var pulling = false
      while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val change = event.changes.firstOrNull { it.id == down.id }
        if (change == null) { if (pulling) state.release(0f); break }
        tracker.addPosition(change.uptimeMillis, change.position)
        val delta = change.position - change.previousPosition
        if (!pulling) {
          if (!change.pressed || change.isConsumed || !enabled()) break
          total += delta
          when {
            -total.y > slop && abs(total.y) > abs(total.x) * 1.5f -> {
              pulling = true
              change.consume()
              state.drag(total.y + slop)
            }
            // Sideways or down is the pages' or the scroll's, not the drawer's.
            abs(total.x) > slop || total.y > slop -> break
          }
        } else {
          change.consume()
          state.drag(delta.y)
          if (!change.pressed) {
            val elapsed = change.uptimeMillis - down.uptimeMillis
            state.release(DrawerDrag.releaseVelocity(tracker.calculateVelocity().y, change.position.y - down.position.y, elapsed))
            break
          }
        }
      }
    }
  }
