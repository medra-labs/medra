package dev.medra.app.ui.feedback

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.medra.app.ui.motion.EaseSoft
import dev.medra.app.ui.motion.LocalContainerMotion
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One item on its way in, in place or out. */
private class Row<T>(val key: Any, item: T, enterFrom: Float) {
  /** The item as it was last seen: what a row that is leaving keeps showing. */
  var item = item
  var leaving by mutableStateOf(false)
  val enter = Animatable(enterFrom)
  val fade = Animatable(1f)
  val fold = Animatable(1f)
}

/** Where everything is, and how each moved, for the animation of the change that just happened. */
private class ListState<T> {
  var rows by mutableStateOf<List<Row<T>>>(emptyList())
  val tops = HashMap<Any, Float>()
  var from: Map<Any, Float> = emptyMap()
  var pending = false
  var travel = Travel.None
  var shifts: Map<Any, Float> = emptyMap()
  var order: Map<Any, Int> = emptyMap()
  val clock = Animatable(Float.MAX_VALUE)

  /** Starts a travel: takes where everything is now as where it was. */
  fun begin() {
    from = HashMap(tops)
    pending = true
  }
}

private class FoldShape(private val share: Float) : Shape {
  override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
    Outline.Rectangle(Rect(0f, 0f, size.width, size.height * share))
}

/**
 * A list whose items find their new place when it changes, instead of jumping, and never over one another
 * (elastic-ui's AnimatedList). Items that go fade where they stand, keeping their room, and only then does the room fold
 * ([collapse]) or the rest move; the rest slide along the line, all the same way, or, where any would cross another (a
 * reorder), fade where they were and come into focus where they land, as a wave. Items that arrive wait until the rest
 * have mostly made room. What is there on the first render comes in as a wave when [appear] is on, and just shows when
 * it is not. [empty] is shown once the last item is gone, never over it. With less motion everything is instant.
 */
@Composable
fun <T> AnimatedList(
  items: List<T>,
  key: (T) -> Any,
  modifier: Modifier = Modifier,
  spacing: Dp = 0.dp,
  appear: Boolean = true,
  collapse: Boolean = true,
  empty: (@Composable () -> Unit)? = null,
  content: @Composable (T) -> Unit,
) {
  val motion = LocalMotion.current
  val timing = listTiming(LocalFeedbackMotion.current, LocalContainerMotion.current, motion)
  val scope = rememberCoroutineScope()
  val animate = !motion.reduced
  val state = remember {
    ListState<T>().also { s ->
      s.rows = items.map { Row(key(it), it, if (appear && animate) 0f else 1f) }
    }
  }
  // The first items come in as a wave, or are just there.
  LaunchedEffect(Unit) {
    if (!appear || !animate) return@LaunchedEffect
    state.rows.forEachIndexed { i, row -> scope.launch { arrive(row, timing.waveDelay(i), timing) } }
  }
  val keys = items.map(key)
  // What each row shows is the item as it is now; a row that is leaving keeps the last one it had.
  val latest = items.associateBy(key)
  SideEffect { state.rows.forEach { row -> latest[row.key]?.let { row.item = it } } }
  LaunchedEffect(keys) {
    val wanted = items.associateBy(key)
    val shown = state.rows.map { it.key }
    val live = state.rows.filter { !it.leaving }.map { it.key }
    val removed = state.rows.filter { !it.leaving && it.key !in wanted }
    val added = keys.filter { it !in shown }
    val shuffled = reordered(live, keys)
    if (removed.isEmpty() && added.isEmpty() && !shuffled) return@LaunchedEffect

    val byKey = state.rows.associateBy { it.key }
    val whole = live.none { it in keys }
    // Items that arrive among others start out of sight; a whole new set is a wave.
    val merged = mergeKeys(shown, keys).map { k -> byKey[k] ?: Row(k, wanted.getValue(k), if (animate) 0f else 1f) }
    // A leaver keeps its room, so the others only move once it is gone, or when something comes in or is reordered.
    val moves = animate && (added.isNotEmpty() || shuffled)
    if (moves) {
      state.begin()
      state.clock.snapTo(0f)
    }
    state.rows = if (animate) merged else merged.filter { !it.leaving && it.key in wanted }
    if (!animate) return@LaunchedEffect

    removed.forEach { row ->
      row.leaving = true
      scope.launch { leave(row, collapse, timing, state) }
    }
    added.forEachIndexed { i, k ->
      val row = state.rows.first { it.key == k }
      scope.launch { arrive(row, timing.enterDelay(keys.indexOf(k), whole, removed.isNotEmpty(), collapse), timing) }
    }
    if (moves) {
      val total = timing.choreographyMillis()
      state.clock.animateTo(total.toFloat(), tween(total, easing = LinearEasing))
    }
  }

  // The empty state comes only once the last items have gone.
  var emptyShown by remember { mutableStateOf(items.isEmpty()) }
  val emptyAppear = remember { Animatable(1f) }
  LaunchedEffect(items.isEmpty()) {
    if (items.isEmpty()) {
      if (animate && state.rows.any { it.leaving }) {
        delay((timing.leaveMillis + if (collapse) timing.foldMillis else 0).toLong())
        emptyAppear.snapTo(0f)
        emptyShown = true
        emptyAppear.animateTo(1f, tween(timing.appearMillis, easing = EaseSoft))
      } else emptyShown = true
    } else emptyShown = false
  }

  Column(modifier) {
    val gap = spacing
    Layout(
      content = {
        state.rows.forEach { row -> key(row.key) { Box(Modifier.layoutId(row.key)) { content(latest[row.key] ?: row.item) } } }
      },
    ) { measurables, constraints ->
      val free = Constraints(constraints.minWidth, constraints.maxWidth, 0, Constraints.Infinity)
      val byKey = state.rows.associateBy { it.key }
      val spacingPx = gap.roundToPx()
      var y = 0f
      val placed = ArrayList<Triple<Placeable, Row<T>, Float>>()
      val tops = HashMap<Any, Float>()
      for (m in measurables) {
        val row = byKey[m.layoutId] ?: continue
        val p = m.measure(free)
        placed += Triple(p, row, y)
        tops[row.key] = y
        // A leaver folds its gap with itself.
        y += (p.height + spacingPx) * row.fold.value
      }
      state.tops.clear()
      state.tops.putAll(tops)
      if (state.pending) {
        state.pending = false
        state.shifts = tops.mapNotNull { (k, top) -> state.from[k]?.let { k to (it - top) } }.toMap()
        state.travel = travelOf(state.shifts.values)
        state.order = tops.entries.filter { (k, _) -> (state.shifts[k] ?: 0f) != 0f }.sortedBy { it.value }.mapIndexed { i, e -> e.key to i }.toMap()
      }
      val width = placed.maxOfOrNull { it.first.width } ?: constraints.minWidth
      val height = (y - if (placed.isNotEmpty()) spacingPx * placed.last().second.fold.value else 0f).roundToInt().coerceAtLeast(0)
      layout(width.coerceIn(constraints.minWidth, constraints.maxWidth), height.coerceIn(constraints.minHeight, constraints.maxHeight)) {
        for ((p, row, top) in placed) {
          p.placeWithLayer(0, top.roundToInt()) {
            var a = row.enter.value * row.fade.value
            val shift = state.shifts[row.key]
            if (shift != null) {
              val elapsed = state.clock.value
              when (state.travel) {
                Travel.Slide -> translationY = slideOffset(shift, elapsed, timing.slideMillis)
                Travel.Wave -> {
                  a *= waveAlpha(elapsed, state.order[row.key] ?: 0, timing.leaveMillis, timing.appearMillis, timing.waveStepMillis, timing.waveMaxIndex)
                  translationY = waveOffset(shift, elapsed, timing.leaveMillis)
                }
                Travel.None -> {}
              }
            }
            alpha = a
            if (row.fold.value < 1f) {
              clip = true
              shape = FoldShape(row.fold.value)
            }
          }
        }
      }
    }
    if (empty != null && emptyShown) Box(Modifier.graphicsLayer { alpha = emptyAppear.value }) { empty() }
  }
}

/** An item comes into focus after [delayMillis]: a plain fade, as on a touch screen. */
private suspend fun <T> arrive(row: Row<T>, delayMillis: Int, timing: ListTiming) {
  delay(delayMillis.toLong())
  row.enter.animateTo(1f, tween(timing.appearMillis, easing = EaseSoft))
}

/** An item goes: it fades where it stands, then its room folds (or goes at once) and the list takes it out. */
private suspend fun <T> leave(row: Row<T>, collapse: Boolean, timing: ListTiming, state: ListState<T>) {
  row.fade.animateTo(0f, tween(timing.leaveMillis, easing = LinearEasing))
  if (collapse) row.fold.animateTo(0f, tween(timing.foldMillis, easing = MedraEase))
  else {
    // Everything below moves up at once: where it was is taken before the room goes, and the clock restarts with it.
    state.begin()
    state.clock.snapTo(0f)
  }
  state.rows = state.rows.filter { it !== row }
  if (!collapse) {
    val total = timing.choreographyMillis()
    state.clock.animateTo(total.toFloat(), tween(total, easing = LinearEasing))
  }
}
