package dev.medra.app.ui.motion

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import kotlin.math.roundToInt

/** Where the ask bar sits on the home, in the root's coordinates, and the radius of its corners: what the chat grows out of. */
class AskBarOrigin {
  var rect by mutableStateOf<Rect?>(null)
  var radius by mutableFloatStateOf(0f)

  /** Set by the home when the bar is what opens the conversation; the conversation that opens takes it, once. */
  var armed = false

  fun takeArmed(): Boolean = armed.also { armed = false }
}

/** Provided by the navigation. Without it (a preview) the bar travels as a shared element instead, or nothing travels. */
val LocalAskBarOrigin = compositionLocalOf<AskBarOrigin?> { null }

/** Marks the home's bar as the box the conversation opens out of and folds back into. */
@Composable
fun Modifier.askBarOrigin(radius: Dp): Modifier {
  val origin = LocalAskBarOrigin.current ?: return this
  val px = with(LocalDensity.current) { radius.toPx() }
  return onGloballyPositioned {
    origin.rect = Rect(it.positionInRoot(), Size(it.size.width.toFloat(), it.size.height.toFloat()))
    origin.radius = px
  }
}

/**
 * The box the chat starts from, in its own coordinates: the home's bar when it is known, and else a bar-sized strip at the
 * bottom, where the conversation's own bar sits.
 */
fun chatStart(origin: Rect?, layer: Offset, width: Float, height: Float, fallbackHeight: Float, fallbackMargin: Float): Rect =
  origin?.translate(-layer) ?: Rect(fallbackMargin, height - fallbackHeight - fallbackMargin, width - fallbackMargin, height - fallbackMargin)

/**
 * Where a box's opening is, for the chat's and for a menu's: [shape] is how far the box has travelled from the bar (0 on it, 1 the whole screen),
 * [elapsed] the milliseconds into the wave its content comes in with, and [out] how much of the content is still there while
 * it leaves (1 whole, 0 gone).
 */
class MorphState(val shape: State<Float>, val elapsed: State<Float>, val out: State<Float>, private val look: ContainerMotion) {
  /** How much of block [index] of the wave shows now. */
  fun alpha(index: Int): Float = look.waveAlpha(elapsed.value, index) * out.value
}

/** The content of block [index] comes into focus in the wave, and leaves at once, before the box folds back. */
fun Modifier.waveIn(morph: MorphState, index: Int): Modifier = graphicsLayer { alpha = morph.alpha(index) }

/**
 * The ask bar grows into the conversation (elastic-ui's ChatMorph). The conversation's box starts exactly on the bar and its
 * edges travel to the whole screen, taking the screen's corners on the way; it is never scaled. [content] is laid out at the
 * screen's size from the start and uncovered in place, so text is never squeezed. It comes into focus from about halfway
 * through the journey as a wave, block by block ([waveIn]); closing, it fades at once and the box folds back faster, on the
 * bar, which is still on the home underneath. The bar's own words fade as the box leaves it. With less motion everything is
 * instant. Outside a transition (a preview) the box is simply the screen.
 */
@Composable
fun ChatMorph(blocks: Int, modifier: Modifier = Modifier, content: @Composable (MorphState) -> Unit) {
  val motion = LocalMotion.current
  val look = LocalContainerMotion.current
  val open = LocalOpenMotion.current
  val origin = LocalAskBarOrigin.current
  val scope = LocalSharedVisibilityScope.current
  // A conversation reached any other way (from the list, from the menu) is just there as a screen; only the bar's grows.
  val fromBar = remember { origin?.takeArmed() ?: false }
  val total = look.waveTotalMillis(blocks).toFloat()
  val state =
    if (scope == null) remember(total) { MorphState(mutableFloatStateOf(1f), mutableFloatStateOf(total), mutableFloatStateOf(1f), look) }
    else {
      val transition = scope.transition
      val shape =
        transition.animateFloat(
          transitionSpec = { motion.tweenOrSnap(if (targetState == EnterExitState.Visible) motion.openMillis else motion.closeMillis, 0, EaseEmphasized) },
          label = "chat-shape",
        ) { if (it == EnterExitState.Visible) 1f else 0f }
      // Opening, the wave starts about halfway through the journey. Leaving, it is left where it was: only [out] moves.
      val elapsed =
        transition.animateFloat(
          transitionSpec = { if (targetState == EnterExitState.Visible) motion.tweenOrSnap(total.toInt(), (motion.openMillis * open.contentDelayShare).toInt(), LinearEasing) else motion.tweenOrSnap(0) },
          label = "chat-wave",
        ) { if (it == EnterExitState.PreEnter) 0f else total }
      val out =
        transition.animateFloat(
          transitionSpec = { if (targetState == EnterExitState.PostExit) motion.tweenOrSnap(look.contentOutMillis, 0, LinearEasing) else motion.tweenOrSnap(0) },
          label = "chat-out",
        ) { if (it == EnterExitState.PostExit) 0f else 1f }
      remember(shape, elapsed, out, look) { MorphState(shape, elapsed, out, look) }
    }

  val density = LocalDensity.current
  var layer by remember { mutableStateOf(Offset.Zero) }
  var full by remember { mutableStateOf(Size.Zero) }
  val bar = MaterialTheme.colorScheme.surfaceVariant
  val ground = MaterialTheme.colorScheme.background
  val corner = with(density) { open.topCorner.toPx() }
  val fallback = with(density) { 52.dp.toPx() }
  val margin = with(density) { 12.dp.toPx() }
  fun start() = chatStart(origin?.rect, layer, full.width, full.height, fallback, margin)
  Box(modifier.fillMaxSize().onGloballyPositioned { layer = it.positionInRoot(); full = Size(it.size.width.toFloat(), it.size.height.toFloat()) }) {
    Box(
      Modifier.fillMaxSize()
        .graphicsLayer {
          val p = if (fromBar) state.shape.value else 1f
          if (p >= 1f) {
            clip = false
            this.shape = RectangleShape
          } else {
            clip = true
            val radius = lerpFloat(origin?.radius ?: corner, 0f, p)
            this.shape = GrowShape(lerpRect(start(), Rect(0f, 0f, size.width, size.height), p), radius, radius)
          }
        }
        .drawBehind { drawRect(lerp(bar, ground, if (fromBar) boxTone(state.shape.value, state.elapsed.value, total) else 1f)) },
    ) {
      content(state)
    }
    // The bar's own words stay where they were while the box leaves them, and fade out as it does.
    if (fromBar && origin?.rect != null) {
      val label = stringResource(R.string.ask)
      Box(
        Modifier
          .layout { measurable, constraints ->
            val r = start()
            val placeable = measurable.measure(Constraints.fixed(r.width.roundToInt().coerceAtLeast(0), r.height.roundToInt().coerceAtLeast(0)))
            layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(r.left.roundToInt(), r.top.roundToInt()) }
          }
          .graphicsLayer { alpha = 1f - fadeOverShare(state.shape.value, look.barLabelShare) },
      ) {
        Text(label, Modifier.align(Alignment.CenterStart).padding(start = 20.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}

/**
 * How far the box has turned from the bar's tone to the screen's (0 the bar's, 1 the screen's). The shape travels fast on the
 * emphasized curve, so the tone follows the wave of the content instead, which starts halfway: the box stays seen as the bar
 * grown while it grows. Closing, the wave is left where it was and the tone follows the shape back to the bar.
 */
fun boxTone(shape: Float, elapsed: Float, total: Float): Float =
  minOf(shape.coerceIn(0f, 1f), if (total <= 0f) 1f else (elapsed / total).coerceIn(0f, 1f))
