package dev.medra.app.ui.home

import dev.medra.app.settings.DrawerSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The drawer opens the same however it is opened: the sheet itself asks for its search, focused with the keyboard up,
 * each time it settles open from closed (DrawerSettings.searchOnOpen).
 */
class DrawerSearchTest {
  private fun sheet(settings: DrawerSettings = DrawerSettings()) = DrawerSheetState(CoroutineScope(Dispatchers.Unconfined), initiallyOpen = false).also {
    it.settings = settings
    it.reduced = true
    it.heightPx = 2000f
  }

  /** Every way the drawer is opened, as the home does it. */
  private val ways: Map<String, (DrawerSheetState) -> Unit> = mapOf(
    // The All apps button, a `medra://drawer` link (a widget, an app's home line held) and the bar's button all call open.
    "button" to { s -> s.open() },
    "link" to { s -> s.open() },
    // A swipe up on the home or the dock, let go past the threshold.
    "slow swipe" to { s -> s.drag(-900f); s.release(0f) },
    // A flick, however short.
    "flick" to { s -> s.drag(-60f); s.release(-4000f) },
  )

  @Test fun everyWayOfOpeningAsksForTheSearchOnce() {
    for ((name, open) in ways) {
      val s = sheet()
      open(s)
      assertTrue("$name opens", s.isOpen)
      assertEquals("$name asks for the search", 1, s.searchRequest)
      // Opened again while open, it does not ask twice.
      s.open()
      assertEquals("$name asks once", 1, s.searchRequest)
    }
  }

  @Test fun closedAgainAndReopenedItAsksAgain() {
    val s = sheet()
    s.open()
    s.close()
    s.drag(-900f)
    s.release(0f)
    assertEquals(2, s.searchRequest)
  }

  @Test fun aSwipeThatFallsBackClosedAsksNothing() {
    val s = sheet()
    s.drag(-100f)
    s.release(0f)
    assertFalse(s.isOpen)
    assertEquals(0, s.searchRequest)
  }

  @Test fun offItOpensToBrowseEveryWay() {
    for ((name, open) in ways) {
      val s = sheet(DrawerSettings(searchOnOpen = false))
      open(s)
      assertTrue("$name opens", s.isOpen)
      assertEquals("$name does not ask", 0, s.searchRequest)
    }
  }

  @Test fun theSearchOpensByDefault() {
    assertTrue(DrawerSettings().searchOnOpen)
  }
}
