package dev.medra.app.ui.actions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.medra.app.ui.motion.ElasticEase
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A short name for an icon that has no word (elastic-ui's Tooltip). There is no pointer to rest on it, so a touch holds:
 * a long press shows the name above it and swallows the release, so it does not also press the button. It goes
 * [dev.medra.app.settings.ActionSettings.hintHoldMillis] after the finger lets go. With [forceShown] it stays up for as
 * long as it is true, for a button whose name follows what it does (an action button while it works). Growing in from
 * 0.97 and fading, and going out quicker, as the reference does.
 */
@Composable
fun Hint(label: String, modifier: Modifier = Modifier, forceShown: Boolean = false, content: @Composable () -> Unit) {
  val look = actionSettings()
  val scope = rememberCoroutineScope()
  var held by remember { mutableStateOf(false) }
  var releasing by remember { mutableStateOf<Job?>(null) }
  val visible = remember { MutableTransitionState(false) }
  visible.targetState = (forceShown || held) && label.isNotBlank()
  val density = LocalDensity.current
  val provider = remember(density) { HintPositioner(density) }
  Box(
    modifier.hintGesture(
      onLongPress = { releasing?.cancel(); held = true },
      onRelease = { releasing = scope.launch { delay(look.hintHoldMillis.toLong()); held = false } },
    ),
  ) {
    content()
    if (visible.currentState || visible.targetState) {
      Popup(popupPositionProvider = provider, properties = PopupProperties(focusable = false, clippingEnabled = false)) {
        AnimatedVisibility(
          visibleState = visible,
          enter = fadeIn(tween(look.hintInMillis, easing = ElasticEase.Emphasized)) + scaleIn(tween(look.hintInMillis, easing = ElasticEase.Emphasized), initialScale = 0.97f, transformOrigin = TransformOrigin(0.5f, 1f)),
          exit = fadeOut(tween(look.hintOutMillis, easing = ElasticEase.Emphasized)) + scaleOut(tween(look.hintOutMillis, easing = ElasticEase.Emphasized), targetScale = 0.99f, transformOrigin = TransformOrigin(0.5f, 1f)),
        ) { HintBubble(label) }
      }
    }
  }
}

/** The bubble: the raised tone with a hairline, small text, no shadow. */
@Composable
private fun HintBubble(label: String) {
  val colors = MaterialTheme.colorScheme
  Surface(shape = RoundedCornerShape(6.dp), color = colors.surfaceContainer, contentColor = colors.onSurface, border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.25f))) {
    Text(label, Modifier.widthIn(max = 256.dp).padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelSmall)
  }
}

private class HintPositioner(private val density: Density) : PopupPositionProvider {
  override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset =
    hintOffset(anchorBounds, popupContentSize, windowSize, gap = with(density) { 6.dp.roundToPx() }, margin = with(density) { 8.dp.roundToPx() })
}

/**
 * Sees a long press before the button under it does (it looks first), and when one happens takes the rest of the gesture,
 * so the button is not pressed as the finger lifts. A tap, or a drag past the slop, is left alone.
 */
private fun Modifier.hintGesture(onLongPress: () -> Unit, onRelease: () -> Unit): Modifier = pointerInput(Unit) {
  awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
      while (true) {
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull Unit
        if (change.changedToUpIgnoreConsumed() || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull Unit
      }
    }
    // Null: the time ran out with the finger still down and in place.
    if (ended != null) return@awaitEachGesture
    onLongPress()
    while (true) {
      val event = awaitPointerEvent(PointerEventPass.Initial)
      event.changes.forEach { it.consume() }
      if (event.changes.none { it.pressed }) break
    }
    onRelease()
  }
}
