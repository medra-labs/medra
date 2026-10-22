package dev.medra.app.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * How many of the items, [heights] tall and [gap] apart, fit whole one under another in [room], counted from the first.
 * Never half of one: the first that does not fit ends the count.
 */
fun wholeFit(heights: List<Int>, gap: Int, room: Int): Int {
  var used = 0
  heights.forEachIndexed { i, h ->
    val next = used + (if (i > 0) gap else 0) + h
    if (next > room) return i
    used = next
  }
  return heights.size
}

/**
 * How a block's items share its height: as many as fit whole, and whether the first stands in its compact form.
 * [shown] are drawn from the top; [tail] says whether the line that opens the rest goes under them.
 */
data class BlockFit(val shown: Int, val compact: Boolean, val tail: Boolean)

/**
 * The one rule for every block that lists things in a fixed height (the day card's pieces, what agents did while the person
 * was away): items at their full size while all of them fit; otherwise as many as fit whole above the line that opens the
 * rest ([tailHeight]); and when not even the first fits, the first in its compact form ([compactFirst]), which stands for
 * the whole and opens it itself, so no line goes under it. Nothing is ever drawn cut.
 */
fun blockFit(heights: List<Int>, gap: Int, room: Int, tailHeight: Int?, compactFirst: Int?): BlockFit {
  if (heights.isEmpty()) return BlockFit(0, compact = false, tail = false)
  if (wholeFit(heights, gap, room) == heights.size) return BlockFit(heights.size, compact = false, tail = false)
  // With no line of its own (a block whose header says how many more), the items take all the room.
  val tail = tailHeight != null
  val shown = wholeFit(heights, gap, if (tailHeight == null) room else room - tailHeight - gap)
  if (shown > 0) return BlockFit(shown, compact = false, tail = tail)
  if (compactFirst != null && compactFirst <= room) return BlockFit(1, compact = true, tail = false)
  // Not even the compact form fits: only the line that opens them all.
  return BlockFit(0, compact = false, tail = tail)
}

/**
 * Items one under another in the height it is given, laid by [blockFit]: [head] on top (told the fit, so it can say how
 * many were left out; null while its height is measured, so it starts nothing then), then the items that fit whole, then
 * [tail] when some were left out. [item] draws one item, in its compact form when asked; only the first is ever asked for it.
 */
@Composable
fun FitColumn(
  count: Int,
  modifier: Modifier = Modifier,
  gap: Dp = 4.dp,
  head: (@Composable (BlockFit?) -> Unit)? = null,
  tail: (@Composable (left: Int) -> Unit)? = null,
  item: @Composable (index: Int, compact: Boolean) -> Unit,
) {
  // A slot of an item that just went (the list got shorter) may draw once more before it is let go: it draws nothing then.
  val latest by rememberUpdatedState(count)
  val drawn: @Composable (Int, Boolean) -> Unit = { i, compact -> if (i < latest) item(i, compact) }
  SubcomposeLayout(modifier) { constraints ->
    val gapPx = gap.roundToPx()
    val loose = Constraints(maxWidth = constraints.maxWidth)
    val room = if (constraints.hasBoundedHeight) constraints.maxHeight else Int.MAX_VALUE
    // Everything is first measured in copies that are never placed and that TalkBack never reads; only what fits is then
    // drawn, so an item left out is not in the screen's tree at all.
    fun measure(slot: String, content: @Composable () -> Unit) =
      subcompose("measure-$slot") { Box(Modifier.clearAndSetSemantics {}) { content() } }.map { it.measure(loose) }
    fun show(slot: String, content: @Composable () -> Unit) = subcompose("show-$slot", content).map { it.measure(loose) }
    // The head and the tail are a line each, as tall whatever the count they say, so their height is known before the fit.
    val headHeight = head?.let { h -> measure("head") { h(null) }.sumOf { it.height } + gapPx } ?: 0
    val tailHeight = tail?.let { t -> measure("tail") { t(1) }.sumOf { it.height } }
    val heights = (0 until count).map { i -> measure("item-$i") { drawn(i, false) }.sumOf { it.height } }
    val itemsRoom = room - headHeight
    val plain = blockFit(heights, gapPx, itemsRoom, tailHeight, null)
    // The compact form is measured only when it is needed: not even the first item fits at its full size.
    val compactHeight = if (count > 0 && plain.shown == 0) measure("item-0-compact") { drawn(0, true) }.sumOf { it.height } else null
    val fit = if (compactHeight != null) blockFit(heights, gapPx, itemsRoom, tailHeight, compactHeight) else plain
    val shown = if (fit.compact) listOf(show("item-0-compact") { drawn(0, true) }) else (0 until fit.shown).map { i -> show("item-$i") { drawn(i, false) } }
    val headParts = head?.let { h -> show("head") { h(fit) } }.orEmpty()
    val tailParts = if (fit.tail && tail != null) show("tail") { tail(count - fit.shown) } else emptyList()
    val blocks = buildList {
      if (headParts.isNotEmpty()) add(headParts)
      addAll(shown)
      if (tailParts.isNotEmpty()) add(tailParts)
    }
    val height = blocks.sumOf { parts -> parts.sumOf { it.height } } + gapPx * (blocks.size - 1).coerceAtLeast(0)
    val width = blocks.flatten().maxOfOrNull { it.width } ?: 0
    layout(constraints.constrainWidth(maxOf(width, constraints.minWidth)), constraints.constrainHeight(height)) {
      var y = 0
      blocks.forEach { parts ->
        parts.forEach { p -> p.placeRelative(0, y); y += p.height }
        y += gapPx
      }
    }
  }
}
