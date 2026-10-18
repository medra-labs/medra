package dev.medra.app.ui.feedback

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.ScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.medra.app.ui.motion.EaseSoft
import dev.medra.app.ui.motion.LocalMotion
import kotlin.math.max
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The room the line moves in, along an edge of [height] with [inset] kept clear at each end. */
internal fun indicatorTrack(height: Float, inset: Float): Float = (height - inset * 2f).coerceAtLeast(0f)

/** Where the top of the line is: always the same length, sliding down the track in proportion to where the page is. */
internal fun indicatorTop(progress: Float, track: Float, length: Float, inset: Float): Float = inset + progress.coerceIn(0f, 1f) * max(0f, track - length)

/** How far the content scrolls when the line is dragged [dy] pixels: in proportion, as a scrollbar's thumb does. */
internal fun indicatorDragScroll(dy: Float, track: Float, length: Float, extent: Float): Float {
  val room = track - length
  return if (room <= 0f) 0f else dy / room * extent
}

/** A scroll counts as the person's own when it follows a touch within [handsMillis]; one the page makes by itself does not. */
internal fun scrolledByHand(now: Long, lastTouch: Long, handsMillis: Int, touching: Boolean): Boolean = touching || now - lastTouch < handsMillis

/** What the indicator needs to know of whatever scrolls. */
internal class IndicatorSource(
  val state: ScrollableState,
  val interactions: InteractionSource,
  val progress: () -> Float,
  val scrollable: () -> Boolean,
  /** How far the content can scroll in all, in pixels (an estimate for a lazy list). */
  val extent: () -> Float,
)

/** A scroll indicator for a column that scrolls with [state] (see [scrollIndicator]). */
fun Modifier.scrollIndicator(state: ScrollState): Modifier =
  scrollIndicator(IndicatorSource(state, state.interactionSource, { if (state.maxValue > 0) state.value / state.maxValue.toFloat() else 0f }, { state.maxValue > 0 }, { state.maxValue.toFloat() }))

/** A scroll indicator for a lazy list. Its length of content is estimated from the items shown. */
fun Modifier.scrollIndicator(state: LazyListState): Modifier =
  scrollIndicator(
    IndicatorSource(
      state,
      state.interactionSource,
      progress = {
        val info = state.layoutInfo
        val shown = info.visibleItemsInfo
        when {
          !state.canScrollBackward -> 0f
          !state.canScrollForward -> 1f
          shown.isEmpty() -> 0f
          else -> {
            val first = shown.first()
            val size = (first.size + info.mainAxisItemSpacing).toFloat().coerceAtLeast(1f)
            val before = state.firstVisibleItemIndex + state.firstVisibleItemScrollOffset / size
            val room = (info.totalItemsCount - shown.size).coerceAtLeast(1)
            (before / room).coerceIn(0f, 1f)
          }
        }
      },
      scrollable = { state.canScrollBackward || state.canScrollForward },
      extent = {
        val info = state.layoutInfo
        val shown = info.visibleItemsInfo
        if (shown.isEmpty()) 0f
        else {
          val average = shown.sumOf { it.size + info.mainAxisItemSpacing }.toFloat() / shown.size
          max(0f, average * info.totalItemsCount - (info.viewportEndOffset - info.viewportStartOffset))
        }
      },
    ),
  )

/**
 * A scrollbar reduced to a short line (elastic-ui's ScrollIndicator): always the same length, 5 dp wide, sliding down
 * the edge as you go, however long the page. Hidden at rest, it shows for a moment when there is first more to scroll
 * to, then while you scroll, fading soon after. It can be dragged. A scroll the page makes on its own, such as a chat
 * following its answer, does not show it. Put it on the scrolling container before its scroll modifier, so it is
 * drawn at the size of the window and not of the content.
 */
internal fun Modifier.scrollIndicator(source: IndicatorSource): Modifier = composed {
  val look = LocalFeedbackMotion.current
  val reduced = LocalMotion.current.reduced
  val density = LocalDensity.current
  val scope = rememberCoroutineScope()
  var shown by remember { mutableStateOf(false) }
  var dragging by remember { mutableStateOf(false) }
  var touching by remember { mutableStateOf(false) }
  var lastTouch by remember { mutableLongStateOf(Long.MIN_VALUE / 2) }
  var hide by remember { mutableStateOf<Job?>(null) }
  fun showFor(millis: Int) {
    shown = true
    hide?.cancel()
    hide = scope.launch {
      kotlinx.coroutines.delay(millis.toLong())
      shown = false
    }
  }
  LaunchedEffect(source.state) {
    source.interactions.interactions.collect { event: Interaction ->
      when (event) {
        is DragInteraction.Start, is PressInteraction.Press -> { touching = true; lastTouch = SystemClock.uptimeMillis() }
        is DragInteraction.Stop, is DragInteraction.Cancel, is PressInteraction.Release, is PressInteraction.Cancel -> { touching = false; lastTouch = SystemClock.uptimeMillis() }
      }
    }
  }
  // A scroll the person makes shows the line; one the page makes on its own moves it unseen.
  LaunchedEffect(source.state) {
    snapshotFlow { source.progress() }.collect {
      if (scrolledByHand(SystemClock.uptimeMillis(), lastTouch, look.indicatorHandsMillis, touching)) showFor(look.indicatorLingerMillis)
    }
  }
  // It flashes when there first is more to see, so the person knows.
  LaunchedEffect(source.state) {
    snapshotFlow { source.scrollable() }.collect { if (it) showFor(look.indicatorFlashMillis) }
  }
  val visible by animateFloatAsState(if (source.scrollable() && (shown || dragging)) 1f else 0f, tween(if (reduced) 0 else look.indicatorFadeMillis, easing = EaseSoft), label = "indicator")
  val grabbed by animateFloatAsState(if (dragging) 1f else 0f, tween(if (reduced) 0 else look.indicatorFadeMillis, easing = EaseSoft), label = "indicator-grab")
  val ink = MaterialTheme.colorScheme.onBackground
  val length = with(density) { look.indicatorLength.toPx() }
  val inset = with(density) { look.indicatorInset.toPx() }
  val edge = with(density) { look.indicatorEdge.toPx() }
  val width = with(density) { look.indicatorWidth.toPx() }
  val widest = with(density) { look.indicatorGrabbedWidth.toPx() }
  val reach = with(density) { 28.dp.toPx() }

  pointerInput(source.state) {
    awaitEachGesture {
      val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
      val track = indicatorTrack(size.height.toFloat(), inset)
      val top = indicatorTop(source.progress(), track, length, inset)
      val onLine = visible > 0.05f && down.position.x >= size.width - reach && down.position.y in (top - inset)..(top + length + inset)
      if (!onLine) return@awaitEachGesture
      down.consume()
      dragging = true
      showFor(look.indicatorLingerMillis)
      while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val change = event.changes.firstOrNull { it.id == down.id } ?: break
        if (!change.pressed) break
        source.state.dispatchRawDelta(indicatorDragScroll(change.positionChange().y, track, length, source.extent()))
        change.consume()
      }
      dragging = false
      showFor(look.indicatorLingerMillis)
    }
  }.drawWithContent {
    drawContent()
    if (visible <= 0.01f) return@drawWithContent
    val track = indicatorTrack(size.height, inset)
    val w = width + (widest - width) * grabbed
    val top = indicatorTop(source.progress(), track, length, inset)
    val alpha = (look.indicatorTone + (look.indicatorGrabbedTone - look.indicatorTone) * grabbed) * visible
    drawRoundRect(ink.copy(alpha = alpha), Offset(size.width - edge - w, top), Size(w, length), CornerRadius(w / 2f))
  }
}
