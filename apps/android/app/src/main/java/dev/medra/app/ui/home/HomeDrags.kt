package dev.medra.app.ui.home

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import dev.medra.app.data.AppEntry

/** Where a drag onto the pages started outside them. */
enum class DragFrom { Drawer, Dock }

/**
 * Something held outside the pages (an app in the drawer, an item of the dock) that becomes a drag once the finger moves:
 * the popup closes, the drawer goes, and the pages follow it as they follow one of their own. [pointer] is in the root's
 * coordinates.
 */
@Stable
class OutsideDrag(val item: HomeItem, val entry: AppEntry?, val from: DragFrom, val start: Offset) {
  var pointer by mutableStateOf(start)
  var active by mutableStateOf(false)
  var released by mutableStateOf(false)
}

/**
 * What the pages, the dock and the drawer share about drags that cross between them: the one coming from outside the pages,
 * and where the dock and its slots are, so an item let go over the dock goes in at the place it was let go.
 */
@Stable
class HomeDrags {
  var outside by mutableStateOf<OutsideDrag?>(null)
  /** The dock's box, in the root's coordinates; empty while it is hidden or folded. */
  var dockBox: Rect = Rect.Zero
  /** Each dock slot's box, in order, in the root's coordinates. */
  var dockSlots: List<Rect> = emptyList()
  /** Where the finger last was, in the root's coordinates. */
  var lastPointer: Offset = Offset.Zero
  /** Where the box that follows the fingers is, in the root's coordinates. */
  var origin: Offset = Offset.Zero

  /** Holds [item] ready to be dragged from [from]: it becomes a drag once the finger moves past the slop. */
  fun arm(item: HomeItem, entry: AppEntry?, from: DragFrom) { outside = OutsideDrag(item, entry, from, lastPointer) }

  fun overDock(at: Offset): Boolean = dockBox != Rect.Zero && dockBox.contains(at)

  /** The place in the dock an item let go at [x] goes to: before the first slot whose middle is right of it. */
  fun dockIndexAt(x: Float): Int = dockIndex(dockSlots.map { it.center.x }, x)
}

/** Before the first of [centres] right of [x], or at the end. */
fun dockIndex(centres: List<Float>, x: Float): Int = centres.indexOfFirst { x < it }.let { if (it < 0) centres.size else it }

/**
 * Follows every finger over the whole window for [drags]: an armed drag becomes a drag once it moves [slopPx], and from
 * then on the touch is the drag's (nothing under it scrolls); letting go ends it. It looks first and takes nothing until
 * then, so everything else works as before.
 */
fun Modifier.followHomeDrags(drags: HomeDrags, slopPx: Float, onStart: (OutsideDrag) -> Unit): Modifier = onGloballyPositioned { drags.origin = it.positionInRoot() }.pointerInput(drags) {
  awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    drags.lastPointer = down.position + drags.origin
    while (true) {
      val event = awaitPointerEvent(PointerEventPass.Initial)
      val change = event.changes.firstOrNull { it.id == down.id } ?: break
      val at = change.position + drags.origin
      drags.lastPointer = at
      val d = drags.outside
      if (d != null && !d.released) {
        d.pointer = at
        if (!d.active && (at - d.start).getDistance() > slopPx && change.pressed) {
          d.active = true
          onStart(d)
        }
        if (d.active) change.consume()
        if (!change.pressed) {
          if (d.active) d.released = true else drags.outside = null
        }
      }
      if (!change.pressed) break
    }
  }
}
