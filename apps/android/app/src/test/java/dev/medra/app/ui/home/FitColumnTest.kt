package dev.medra.app.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

/** The one rule for blocks that list things in a fixed height: whole items only, never half of one. */
class FitColumnTest {
  @Test
  fun `items are counted whole from the top`() {
    assertEquals(0, wholeFit(emptyList(), 4, 100))
    assertEquals(2, wholeFit(listOf(40, 40, 40), 4, 100))
    assertEquals(3, wholeFit(listOf(30, 30, 30), 4, 98))
    assertEquals(2, wholeFit(listOf(30, 30, 30), 4, 97))
    // A tall one ends the count even when a short one after it would fit.
    assertEquals(1, wholeFit(listOf(30, 90, 10), 4, 100))
    assertEquals(0, wholeFit(listOf(120), 4, 100))
  }

  @Test
  fun `every case of a block, from all fitting to only the line that opens them`() {
    data class Case(val heights: List<Int>, val room: Int, val tail: Int?, val compact: Int?, val fit: BlockFit)
    val table = listOf(
      // All fit: no line under them.
      Case(listOf(30, 30), 100, 24, 20, BlockFit(2, compact = false, tail = false)),
      // Some fit: the line that opens the rest takes its room under them.
      Case(listOf(30, 30, 30), 90, 24, 20, BlockFit(1, compact = false, tail = true)),
      // A block whose header says how many more has no line of its own: the items take the room.
      Case(listOf(30, 30, 30), 90, null, 20, BlockFit(2, compact = false, tail = false)),
      // Not even the first fits: its compact form stands for the whole, with no line under it.
      Case(listOf(120, 30), 90, 24, 80, BlockFit(1, compact = true, tail = false)),
      Case(listOf(120), 90, null, 60, BlockFit(1, compact = true, tail = false)),
      // Not even the compact form fits: only the line.
      Case(listOf(120), 90, 24, 100, BlockFit(0, compact = false, tail = true)),
      Case(emptyList(), 90, 24, null, BlockFit(0, compact = false, tail = false)),
    )
    table.forEach { c -> assertEquals(c.toString(), c.fit, blockFit(c.heights, 4, c.room, c.tail, c.compact)) }
  }
}
