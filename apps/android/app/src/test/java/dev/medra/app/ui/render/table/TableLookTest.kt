package dev.medra.app.ui.render.table

import dev.medra.app.contract.ColumnKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TableLookTest {
  @Test
  fun aFoldShowsItsRowsOnlyWhenItHidesEnough() {
    // count, fold, least hidden -> rows shown
    val table = listOf(
      Triple(8, 4, 2) to 4,
      Triple(5, 4, 2) to 5,
      Triple(6, 4, 2) to 4,
      Triple(3, null, 2) to 3,
      Triple(8, 0, 2) to 8,
      Triple(4, 4, 1) to 4,
      Triple(5, 4, 1) to 4,
    )
    for ((input, shown) in table) assertEquals(input.toString(), shown, shownRows(input.first, input.second, input.third))
  }

  @Test
  fun rowsBecomeCardsWhenAskedOrWhenTextColumnsDoNotFit() {
    val words = listOf(ColumnKind.Text, ColumnKind.Text, ColumnKind.Text)
    val figures = listOf(ColumnKind.Text, ColumnKind.Number, ColumnKind.Bar)
    assertTrue(showsCards(true, figures, listOf(10f, 10f, 10f), 300f, 3))
    assertFalse(showsCards(false, words, listOf(200f, 200f, 200f), 300f, 3))
    assertTrue(showsCards(null, words, listOf(120f, 120f, 120f), 300f, 3))
    assertFalse(showsCards(null, words, listOf(90f, 90f, 90f), 300f, 3))
    // Figures do not count: a wide table of numbers stays a table.
    assertFalse(showsCards(null, figures, listOf(200f, 200f, 200f), 300f, 3))
    assertFalse(showsCards(null, words.take(2), listOf(200f, 200f), 300f, 3))
  }

  @Test
  fun columnsShareTheRoomTheyHaveOrGiveUpWhatTheyCan() {
    // Room to spare: shared in proportion.
    assertEquals(listOf(100f, 200f), columnWidths(listOf(50f, 100f), listOf(50f, 100f), 300f))
    // Too wide: the text column wraps, the figure keeps its width.
    assertEquals(listOf(100f, 200f), columnWidths(listOf(100f, 300f), listOf(100f, 80f), 300f))
    // Even the least is too wide: all shrink alike.
    assertEquals(listOf(100f, 200f), columnWidths(listOf(200f, 400f), listOf(200f, 400f), 300f))
    assertEquals(300f, columnWidths(listOf(120f, 160f, 200f), listOf(60f, 50f, 70f), 300f).sum(), 1e-3f)
  }

  @Test
  fun barsTakeRoomOnlyFromWhatOthersCanSpare() {
    val kinds = listOf(ColumnKind.Text, ColumnKind.Bar, ColumnKind.Less)
    // Room to spare above the others' least: the bar grows to its share, the total stays.
    assertEquals(listOf(80f, 150f, 70f), widenBars(listOf(100f, 100f, 100f), listOf(80f, 60f, 70f), kinds, 150f))
    // Not enough: it takes what there is and nobody goes below their least.
    assertEquals(listOf(90f, 120f, 90f), widenBars(listOf(100f, 100f, 100f), listOf(90f, 60f, 90f), kinds, 150f))
    // Already wide enough, or no bars: unchanged.
    assertEquals(listOf(100f, 200f, 100f), widenBars(listOf(100f, 200f, 100f), listOf(80f, 60f, 70f), kinds, 150f))
  }
}
