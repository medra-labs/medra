package dev.medra.app.ui.apps

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.settings.HomeLineSettings
import dev.medra.app.settings.HomeLineWithGestures
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import kotlin.math.abs
import kotlin.math.hypot

/** How the phone is navigated: by three buttons, by two (an old pill), or by gestures from the screen's edges. */
enum class NavigationMode { ThreeButton, TwoButton, Gestures }

/**
 * The phone's navigation mode from `Settings.Secure.navigation_mode` (0 three buttons, 1 two buttons, 2 gestures; the same
 * value on Pixel and on Samsung's One UI). Anything else, or nothing, counts as gestures: the plan for gestures leaves the
 * system's bar alone, so a wrong guess there costs a redundant line and never a lost gesture.
 */
fun navigationModeOf(raw: Int?): NavigationMode = when (raw) {
  0 -> NavigationMode.ThreeButton
  1 -> NavigationMode.TwoButton
  else -> NavigationMode.Gestures
}

/** What the home line does in one navigation mode (see [homeLinePlan]). */
data class HomeLinePlan(
  /** Whether the line is drawn. */
  val shown: Boolean,
  /** Whether Medra hides the system's navigation bar for as long as the app is up. */
  val hideSystemBar: Boolean,
  /** Whether the line and its strip rest above the strip the system keeps at the bottom edge for its own gesture. */
  val aboveSystemEdge: Boolean,
)

/**
 * The one rule for how the home line lives with the phone's navigation, whatever the mode. With buttons the system has no
 * gesture at the bottom edge, so Medra hides its bar and the line takes the swipe there. With gestures the system owns the
 * bottom edge: a swipe that starts on it is taken from the app (the app only hears a cancel) and goes to the system's
 * home, or its recents when held, and an app cannot exclude that strip (only the side edges can be). So the bar stays,
 * and the line, with the swipe that is Medra's, sits above the strip, or it is left to the system's pill when
 * [HomeLineSettings.withGestureNavigation] says [HomeLineWithGestures.Off].
 */
fun homeLinePlan(mode: NavigationMode, settings: HomeLineSettings): HomeLinePlan = when {
  !settings.enabled -> HomeLinePlan(shown = false, hideSystemBar = false, aboveSystemEdge = false)
  mode != NavigationMode.Gestures -> HomeLinePlan(shown = true, hideSystemBar = true, aboveSystemEdge = false)
  settings.withGestureNavigation == HomeLineWithGestures.Above -> HomeLinePlan(shown = true, hideSystemBar = false, aboveSystemEdge = true)
  else -> HomeLinePlan(shown = false, hideSystemBar = false, aboveSystemEdge = false)
}

/**
 * Whether Medra hides the system's navigation bar where it puts its own controls at the bottom edge, in this navigation
 * mode: the same answer [homeLinePlan] gives for the home line, so the home's bar and an app's line never disagree. With
 * gestures the strip at the edge is the system's and the bar stays; the controls rest above it.
 */
fun hidesSystemBar(mode: NavigationMode, settings: HomeLineSettings): Boolean = homeLinePlan(mode, settings.copy(enabled = true)).hideSystemBar

/** How the phone is navigated now, from `Settings.Secure.navigation_mode`; gestures when it cannot be read ([navigationModeOf]). */
fun navigationModeNow(context: android.content.Context): NavigationMode =
  navigationModeOf(android.provider.Settings.Secure.getInt(context.contentResolver, "navigation_mode", -1).takeIf { it >= 0 })

/** Where a swipe up from the home line takes the person when it is let go. */
enum class HomeLineGesture { Home, Drawer }

/**
 * Whether a swipe up from the home line has engaged all the apps, as the iPhone's swipe that stops engages its app
 * switcher: taken [upDp] up and stopped for [stillMillis], or taken past [HomeLineSettings.drawerDragDp] without stopping.
 */
fun homeLineEngaged(upDp: Float, stillMillis: Long, settings: HomeLineSettings): Boolean =
  upDp >= settings.drawerDragDp || (upDp >= settings.holdMinDp && stillMillis >= settings.holdMillis)

/**
 * What a swipe up from the home line does when it is let go [upDp] up, moving up at [velocityUpDp] dp a second (negative
 * is down), with all the apps [engaged] or not. A flick up goes home whatever came before, as on the iPhone; a flick back
 * down puts it away; an engaged swipe opens all the apps; otherwise it goes home past [HomeLineSettings.homeSwipeDp], and
 * short of that nothing happens.
 */
fun homeLineRelease(upDp: Float, velocityUpDp: Float, engaged: Boolean, settings: HomeLineSettings): HomeLineGesture? = when {
  velocityUpDp >= settings.flingDpPerSecond -> HomeLineGesture.Home
  velocityUpDp <= -settings.flingDpPerSecond -> null
  engaged -> HomeLineGesture.Drawer
  upDp >= settings.homeSwipeDp -> HomeLineGesture.Home
  else -> null
}

/** How far the line rises for a finger [upDp] up: with it at first, then slower, never past [HomeLineSettings.followDp]. */
fun homeLineLift(upDp: Float, settings: HomeLineSettings): Float {
  val cap = settings.followDp.toFloat()
  if (upDp <= 0f || cap <= 0f) return 0f
  return cap * (1f - 1f / (1f + upDp / cap))
}

/** What the home line shows while a finger moves it: how far it has risen, in dp, and whether all the apps are engaged. */
@Stable
class HomeLineState {
  var liftDp by mutableFloatStateOf(0f)
    internal set
  var engaged by mutableStateOf(false)
    internal set
  var moving by mutableStateOf(false)
    internal set

  internal fun reset() { liftDp = 0f; engaged = false; moving = false }
}

/**
 * Watches every gesture of the window from above, so the app keeps its own, and takes one only when it starts in the strip
 * over the bottom edge ([HomeLineSettings.touchDp]) and goes up past [HomeLineSettings.slopDp] more than sideways; a tap
 * there still reaches the app. From then on the moves are the line's: it rises with the finger, engages all the apps when
 * the finger stops or goes far ([homeLineEngaged]; [onEngaged] gives the tick), and [onDone] hears where it goes when it
 * is let go ([homeLineRelease]). [enabled] is read at each gesture: off while the keyboard is up. [edgePx] is the strip
 * the system keeps at the bottom edge, read at each gesture; the gesture's own strip rests above it.
 */
fun Modifier.homeLineGesture(state: HomeLineState, settings: HomeLineSettings, enabled: () -> Boolean, edgePx: () -> Int = { 0 }, onEngaged: () -> Unit, onDone: (HomeLineGesture?) -> Unit): Modifier =
  pointerInput(state, settings) {
    val zone = settings.touchDp.dp.toPx()
    val slop = settings.slopDp.dp.toPx()
    val still = settings.holdStillDp.dp.toPx()
    awaitEachGesture {
      val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
      val edge = edgePx()
      if (!enabled() || down.position.y < size.height - edge - zone || down.position.y > size.height - edge) return@awaitEachGesture
      val tracker = VelocityTracker()
      tracker.addPosition(down.uptimeMillis, down.position)
      var taken = false
      var stillAt = down.position
      var stillSince = down.uptimeMillis
      var now = down.uptimeMillis
      fun upDp(at: Offset) = ((down.position.y - at.y) / density).coerceAtLeast(0f)
      fun follow(at: Offset) {
        if (hypot(at.x - stillAt.x, at.y - stillAt.y) > still) { stillAt = at; stillSince = now }
        val up = upDp(at)
        state.liftDp = homeLineLift(up, settings)
        if (!state.engaged && homeLineEngaged(up, now - stillSince, settings)) { state.engaged = true; onEngaged() }
      }
      try {
        while (true) {
          // A finger that stops sends nothing: while a hold could still engage, the wait ends by itself so it is counted.
          val change: PointerInputChange? = if (taken && !state.engaged) {
            val wait = (settings.holdMillis - (now - stillSince)).coerceAtLeast(16L)
            val event = withTimeoutOrNull(wait) { awaitPointerEvent(PointerEventPass.Initial) }
            if (event == null) { now += wait; follow(stillAt); continue }
            event.changes.firstOrNull { it.id == down.id }
          } else awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
          if (change == null) { if (taken) onDone(null); break }
          now = change.uptimeMillis
          tracker.addPosition(change.uptimeMillis, change.position)
          if (!taken) {
            if (!change.pressed || !enabled()) break
            val total = change.position - down.position
            when {
              -total.y > slop && abs(total.y) > abs(total.x) -> { taken = true; state.moving = true; change.consume(); stillAt = change.position; stillSince = now }
              // Sideways or down is the app's.
              abs(total.x) > slop || total.y > slop -> break
            }
            continue
          }
          change.consume()
          if (!change.pressed) {
            val velocityUp = -tracker.calculateVelocity().y / density
            onDone(homeLineRelease(upDp(change.position), velocityUp, state.engaged, settings))
            break
          }
          follow(change.position)
        }
      } finally {
        state.reset()
      }
    }
  }

/**
 * The home line: a short rounded line at the bottom centre, in the ink that reads over what is under it ([light]: the
 * screen there is light). It rises a little with the finger and settles back on Medra's curve when let go, at once with
 * less motion. For TalkBack, which cannot swipe it, a tap goes home and its action opens all the apps.
 */
@Composable
fun HomeLine(state: HomeLineState, settings: HomeLineSettings, light: Boolean, onHome: () -> Unit, onDrawer: () -> Unit, modifier: Modifier = Modifier) {
  val ink = (if (light) Color(0xFF1C1B1F) else Color.White).copy(alpha = settings.inkAlpha)
  val home = stringResource(R.string.home)
  val allApps = stringResource(R.string.all_apps)
  val reduced = LocalMotion.current.reduced
  val lift = animateFloatAsState(state.liftDp, if (state.moving || reduced) snap() else tween(settings.settleMillis, easing = MedraEase), label = "home line")
  Box(
    modifier.fillMaxWidth().height((settings.bottomDp * 2 + settings.heightDp).dp)
      .semantics {
        contentDescription = home
        onClick(label = home) { onHome(); true }
        customActions = listOf(CustomAccessibilityAction(allApps) { onDrawer(); true })
      },
    contentAlignment = Alignment.BottomCenter,
  ) {
    Box(
      Modifier.padding(bottom = settings.bottomDp.dp).size(settings.widthDp.dp, settings.heightDp.dp)
        .graphicsLayer { translationY = -lift.value.dp.toPx() }
        .background(ink, CircleShape),
    )
  }
}
