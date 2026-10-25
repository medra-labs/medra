package dev.medra.app.ui.components

import dev.medra.app.settings.ListSettings
import org.junit.Assert.assertEquals
import org.junit.Test

/** A list that grows with use shows its first few in place and the rest behind "Ver todo", whatever its length. */
class CappedTest {
  @Test
  fun every_length_shows_at_most_the_setting_and_counts_the_rest() {
    val shown = ListSettings().shown
    for (n in listOf(0, 1, shown - 1, shown, shown + 1, 30, 200)) {
      val items = (1..n).toList()
      val c = capped(items, shown)
      assertEquals("$n items", minOf(n, shown), c.shown.size)
      assertEquals("$n items", items.take(shown), c.shown)
      assertEquals("$n items", maxOf(0, n - shown), c.more)
    }
  }

  @Test
  fun the_cap_is_a_setting() {
    assertEquals(3, capped((1..10).toList(), 3).shown.size)
    assertEquals(7, capped((1..10).toList(), 3).more)
  }
}
