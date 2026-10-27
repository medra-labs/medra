package dev.medra.app.ui.home

import android.app.Activity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.medra.app.R
import dev.medra.app.settings.BarButton
import dev.medra.app.settings.BarSettings
import dev.medra.app.theme.Violet
import dev.medra.app.ui.actions.Hint
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.opensFrom
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.delay

/**
 * Medra's own bottom bar, which stands in for the system navigation bar while Medra is in front: by default the three
 * buttons of a Samsung S21, open apps, home and back (docs/DECISIONS.md, "The bottom of the home is a dock and three
 * buttons"), icons only, each with its name on a long press. Back asks the activity's back dispatcher, exactly as the
 * system's button does, so predictive back and every back handler keep working. Home goes to the first page of the home;
 * held, or slid up from, it opens Medra's field with the microphone ([onTalk]); it shows the agents in [home]. Open apps
 * shows the cards of what is open. A button that cannot do anything now (Back on the home, with nothing to go back from)
 * is dimmed and does not press. All apps, Conversations, Agents and Settings can be put back in the bar from [BarSettings].
 */
@Composable
fun MedraBar(
  settings: BarSettings,
  canGoBack: Boolean,
  onBack: () -> Unit,
  onHome: () -> Unit,
  onAllApps: () -> Unit,
  modifier: Modifier = Modifier,
  onOpenApps: () -> Unit = {},
  onTalk: () -> Unit = {},
  onConversations: () -> Unit = {},
  onAgents: () -> Unit = {},
  onSettings: () -> Unit = {},
  /** What the agents are doing, shown by the home button. */
  home: HomeButtonState = HomeButtonState.Rest,
  /** Show the one quiet line over Home that says holding it talks to Medra. */
  teachHold: Boolean = false,
  /** Over a photo wallpaper the bar sits on glass, as the blocks and the page dots do, so its icons read on the picture. */
  glass: PhotoGlass = PhotoGlass(),
) {
  Row(modifier.fillMaxWidth().height(settings.heightDp.dp).photoGlass(glass, corner = 24.dp, insetX = 16.dp, insetY = 2.dp), verticalAlignment = Alignment.CenterVertically) {
    settings.buttons.forEach { button ->
      when (button) {
        BarButton.OpenApps -> BarButtonView("open-apps", stringResource(R.string.open_apps), onClick = onOpenApps)
        BarButton.Back -> BarButtonView("chevron-left", stringResource(R.string.back), enabled = canGoBack, onClick = onBack)
        BarButton.Home -> HomeButtonView(settings, home, teachHold, onTap = onHome, onTalk = onTalk)
        BarButton.AllApps -> BarButtonView("layout-grid", stringResource(R.string.all_apps), onClick = onAllApps, opensDrawer = true)
        BarButton.Conversations -> BarButtonView("messages-square", stringResource(R.string.conversations), onClick = onConversations)
        BarButton.Agents -> BarButtonView("users", stringResource(R.string.agents_and_apps), onClick = onAgents)
        BarButton.Settings -> BarButtonView("settings", stringResource(R.string.medra_settings), onClick = onSettings)
      }
    }
  }
}

@Composable
private fun RowScope.BarButtonView(icon: String, label: String, enabled: Boolean = true, opensDrawer: Boolean = false, onClick: () -> Unit) {
  val shape = RoundedCornerShape(24.dp)
  Hint(label, Modifier.weight(1f).fillMaxHeight()) {
    Box(
      Modifier.fillMaxHeight().fillMaxWidth().opensFrom(if (opensDrawer) "drawer" else "bar:$icon", 24.dp)
        .pressTone(shape, enabled = enabled, onClick = onClick).semantics { contentDescription = label },
      contentAlignment = Alignment.Center,
    ) {
      val tint = MaterialTheme.colorScheme.onSurfaceVariant
      val alpha = Modifier.graphicsLayer { this.alpha = if (enabled) 1f else 0.35f }
      // Open apps is three upright lines, as on a Samsung: Lucide has no such icon.
      if (icon == "open-apps") Canvas(Modifier.size(20.dp).then(alpha)) {
        val w = 1.8.dp.toPx()
        listOf(0.25f, 0.5f, 0.75f).forEach { x -> drawLine(tint, Offset(size.width * x, size.height * 0.21f), Offset(size.width * x, size.height * 0.79f), w, StrokeCap.Round) }
      }
      else lucide(icon)?.let { Icon(it, null, Modifier.size(22.dp).then(alpha), tint = tint) }
    }
  }
}

/**
 * The home button: the usual circle, violet with a dot turning round it while an agent works, hopping while one waits.
 * A tap goes home; a hold, or a slide up from it, talks to Medra ([homeGesture]); it grows a little while held so the
 * hold is seen being counted. With less motion the dot and the hop stand still and the colour alone says it.
 */
@Composable
private fun RowScope.HomeButtonView(settings: BarSettings, state: HomeButtonState, teach: Boolean, onTap: () -> Unit, onTalk: () -> Unit) {
  val motion = LocalMotion.current
  val density = LocalDensity.current
  val label = stringResource(R.string.home)
  val talkLabel = stringResource(R.string.talk_to_medra)
  val tap by rememberUpdatedState(onTap)
  val talk by rememberUpdatedState(onTalk)
  var pressing by remember { mutableStateOf(false) }
  val grow by animateFloatAsState(if (pressing && !motion.reduced) settings.holdScale else 1f, tween(if (pressing) settings.holdHomeMillis else 200, easing = MedraEase), label = "hold")
  val agent = state != HomeButtonState.Rest
  val ink = if (agent) Violet else MaterialTheme.colorScheme.onSurfaceVariant
  val turn = remember { Animatable(0f) }
  LaunchedEffect(state, motion.reduced) {
    turn.snapTo(0f)
    if (state == HomeButtonState.Working && !motion.reduced) while (true) { turn.animateTo(360f, tween(settings.workSpinMillis, easing = LinearEasing)); turn.snapTo(0f) }
  }
  val hop = remember { Animatable(0f) }
  LaunchedEffect(state, motion.reduced) {
    hop.snapTo(0f)
    // The prototype's hop: up at 28% of the beat, down by 55%, then still until the next one.
    if (state == HomeButtonState.Waiting && !motion.reduced) while (true) {
      hop.animateTo(1f, tween((settings.waitHopMillis * 0.28f).toInt(), easing = MedraEase))
      hop.animateTo(0f, tween((settings.waitHopMillis * 0.27f).toInt(), easing = MedraEase))
      delay((settings.waitHopMillis * 0.45f).toLong())
    }
  }
  val stateWords = when (state) {
    HomeButtonState.Rest -> null
    HomeButtonState.Working -> stringResource(R.string.home_agent_working)
    HomeButtonState.Waiting -> stringResource(R.string.home_agent_waiting)
  }
  val hopPx = with(density) { settings.waitHopDp.dp.toPx() }
  val swipePx = if (settings.swipeUpTalks) with(density) { settings.swipeUpDp.dp.toPx() } else Float.POSITIVE_INFINITY
  // A blank label never shows: the line over Home is only the one that teaches the hold, once.
  Hint(if (teach) stringResource(R.string.teach_hold_home) else "", Modifier.weight(1f).fillMaxHeight(), forceShown = teach) {
    Box(
      Modifier.fillMaxHeight().fillMaxWidth().testTag("bar-home")
        .semantics {
          contentDescription = label
          role = Role.Button
          stateWords?.let { stateDescription = it }
          onClick { tap(); true }
          customActions = listOf(CustomAccessibilityAction(talkLabel) { talk(); true })
        }
        .pointerInput(settings) {
          awaitEachGesture {
            val down = awaitFirstDown()
            pressing = true
            val start = down.uptimeMillis
            var decided: HomeGesture? = null
            var lost = false
            // Waits for the finger to go up, slide up far enough or stay long enough, whichever comes first.
            withTimeoutOrNull(settings.holdHomeMillis.toLong()) {
              while (decided == null) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null) { lost = true; break }
                val up = down.position.y - change.position.y
                decided = homeGesture(change.uptimeMillis - start, up, !change.pressed, settings.holdHomeMillis, swipePx)
                if (decided != null) change.consume()
              }
            }
            pressing = false
            if (lost) return@awaitEachGesture
            when (decided ?: HomeGesture.Hold) {
              HomeGesture.Tap -> tap()
              HomeGesture.Hold, HomeGesture.SwipeUp -> {
                talk()
                // The rest of the touch belongs to the field that just opened, not to a second tap.
                do { val e = awaitPointerEvent(); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
              }
            }
          }
        },
      contentAlignment = Alignment.Center,
    ) {
      Canvas(Modifier.size(24.dp).graphicsLayer { scaleX = grow; scaleY = grow; translationY = -hop.value * hopPx }) {
        val stroke = 1.8.dp.toPx()
        drawCircle(ink, radius = size.minDimension * 7f / 24f, style = Stroke(stroke))
        if (state == HomeButtonState.Working) rotate(turn.value) {
          // The dot that turns round Home, on a ring a little outside the circle.
          drawCircle(Violet, radius = 2.5.dp.toPx(), center = Offset(center.x, center.y - size.minDimension / 2f - 2.dp.toPx()))
        }
      }
    }
  }
}

/**
 * While Medra's bar is [on], the system's navigation bar is hidden for as long as this window is up, and comes back when
 * it is left. A swipe from the edge still shows the system's for a moment. Every Medra window with the bar calls it, so
 * the bar is the same in an app's own task as on the home.
 */
@Composable
fun HideSystemNavigationBar(on: Boolean) {
  val view = LocalView.current
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(on, view) {
    val window = (view.context as? Activity)?.window
    val controller = window?.let { WindowCompat.getInsetsController(it, view) }
    if (on && controller != null) {
      controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      controller.hide(WindowInsetsCompat.Type.navigationBars())
    }
    onDispose { controller?.show(WindowInsetsCompat.Type.navigationBars()) }
  }
  // The system shows its bars again after some things (a dialog, coming back to the window): they are sent away again.
  LaunchedEffect(on, view) {
    if (!on) return@LaunchedEffect
    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      val window = (view.context as? Activity)?.window ?: return@repeatOnLifecycle
      WindowCompat.getInsetsController(window, view).hide(WindowInsetsCompat.Type.navigationBars())
    }
  }
}
