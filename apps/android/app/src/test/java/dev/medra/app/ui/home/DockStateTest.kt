package dev.medra.app.ui.home

import dev.medra.app.data.AppEntry
import dev.medra.app.ui.motion.fractionOf
import dev.medra.app.ui.motion.staggerDelays
import dev.medra.app.ui.motion.wipeStops
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DockStateTest {
  @Test
  fun dockFoldsInAConversationOnlyWhenTheSettingSaysSo() {
    assertEquals(DockMode.Shown, dockModeFor(Place.Home, hideInConversation = true))
    assertEquals(DockMode.Folded, dockModeFor(Place.Conversation, hideInConversation = true))
    assertEquals(DockMode.Shown, dockModeFor(Place.Conversation, hideInConversation = false))
    assertEquals(DockMode.Gone, dockModeFor(Place.Elsewhere, hideInConversation = true))
  }

  @Test
  fun handleBringsTheAppsBackOnlyWhenFolded() {
    assertFalse(DockMode.Folded.isOpen(peeking = false))
    assertTrue(DockMode.Folded.isOpen(peeking = true))
    assertTrue(DockMode.Shown.isOpen(peeking = false))
    assertFalse(DockMode.Gone.isOpen(peeking = true))
    assertTrue(DockMode.Folded.hasHandle())
    assertFalse(DockMode.Shown.hasHandle())
    assertFalse(DockMode.Gone.hasHandle())
  }

  @Test
  fun splitsTheFirstAppsIntoTheDock() {
    val apps = List(6) { AppEntry("App $it", "pkg.$it") }
    val (dock, rest) = splitDock(apps, 4)
    assertEquals(4, dock.size)
    assertEquals(2, rest.size)
    assertEquals(apps, splitDock(apps, 99).first)
    assertEquals(apps, splitDock(apps, 0).second)
  }

  @Test
  fun appsStartOneAfterAnother() {
    assertEquals(listOf(0, 45, 90, 135), staggerDelays(4, 45))
    assertEquals(listOf(0, 0), staggerDelays(2, 0))
    assertEquals(emptyList<Int>(), staggerDelays(-1, 45))
  }

  @Test
  fun sharesOfADuration() {
    assertEquals(150, fractionOf(500, 0.3f))
    assertEquals(500, fractionOf(500, 2f))
    assertEquals(0, fractionOf(500, -1f))
  }

  @Test
  fun wipeEdgeSweepsTopToBottomAndEndsAtTheExtremes() {
    // Coming in: nothing at first, everything at the end.
    assertTrue(wipeStops(0f, 0.35f, leaving = false).all { it.second == 0f })
    assertTrue(wipeStops(1f, 0.35f, leaving = false).all { it.second == 1f })
    // Going out: everything at first, nothing at the end.
    assertTrue(wipeStops(1f, 0.35f, leaving = true).all { it.second == 1f })
    assertTrue(wipeStops(0f, 0.35f, leaving = true).all { it.second == 0f })
    // Halfway coming in, the top is shown before the bottom; going out, the top is gone before the bottom.
    val entering = wipeStops(0.5f, 0.35f, leaving = false)
    assertTrue(entering.first().second > entering.last().second)
    val leaving = wipeStops(0.5f, 0.35f, leaving = true)
    assertTrue(leaving.first().second < leaving.last().second)
    assertTrue(entering.zipWithNext().all { (a, b) -> a.first <= b.first })
  }

  @Test
  fun `the screens get what the dock leaves, never less than nothing`() {
    assertEquals(2158, screensHeight(2400, 242))
    assertEquals(2400, screensHeight(2400, 0))
    assertEquals(0, screensHeight(100, 242))
  }
}
