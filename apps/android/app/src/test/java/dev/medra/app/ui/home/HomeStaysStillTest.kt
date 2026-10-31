package dev.medra.app.ui.home

import androidx.compose.ui.unit.IntOffset
import dev.medra.app.ui.connection.connectionRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Nothing on the home moves unless the person moves it: the rules that keep it still while what is around it settles. */
class HomeStaysStillTest {
  @Test fun theHomeKeepsOneHeightWhileTheDockFoldsAndUnfolds() {
    val total = 2200
    val dock = 260
    val bar = 144
    // Every frame of the dock coming back after a screen above the home: the screens' height changes, the home's does not.
    val heights = listOf(0f, 0.25f, 0.5f, 0.75f, 1f).map { fold -> screensHeight(total, (dock * fold).toInt() + bar) }
    assertEquals(5, heights.toSet().size)
    val kept = listOf(0f, 0.25f, 0.5f, 0.75f, 1f).map { homeRoom(total, dock, bar, keyboardShapes = false) }
    assertEquals(setOf(total - dock - bar), kept.toSet())
    // Fully open, the home's height is the screens' height, so nothing is cut or left over.
    assertEquals(screensHeight(total, dock + bar), homeRoom(total, dock, bar, false))
    // A keyboard that reshapes the screens is followed.
    assertNull(homeRoom(total, dock, bar, keyboardShapes = true))
  }

  @Test fun aCellThatChangesSizeMovesNothingThatStays() {
    // An item at row 2, column 1: its place follows the cell's size at once, no slide from where it was.
    assertEquals(IntOffset(90, 256), gridSlot(1f, 2f, 90f, 128f))
    assertEquals(IntOffset(90, 240), gridSlot(1f, 2f, 90f, 120f))
    // Moving between cells slides through the fractions.
    assertEquals(IntOffset(135, 192), gridSlot(1.5f, 1.5f, 90f, 128f))
  }

  @Test fun comingBackFromAnAppKeepsThePage() {
    // Home pressed on the home goes to the first page; coming back from another app leaves it where it was.
    assertTrue(homePressGoesFirst(alreadyOnHome = true))
    assertFalse(homePressGoesFirst(alreadyOnHome = false))
  }

  @Test fun theHomeAppearsOnceWhole() {
    // Nothing is drawn from an empty stand-in while the saved home is read; once read, or failed, it shows.
    assertFalse(homeShows(HomeUiState.Loading))
    assertTrue(homeShows(HomeUiState.Ready(emptyList(), HomeModel(HomeLayout(), emptyMap()))))
    assertTrue(homeShows(HomeUiState.Error(RuntimeException())))
  }

  @Test fun theConnectionLineDoesNotPushTheHome() {
    val status = 63
    val withLine = 63 + 48
    // On the home, the room is the status bar's whether the line shows or not, and from the first frame.
    for (line in listOf(0, status, withLine)) assertEquals(status, connectionRoom(line, status, homeInFront = true))
    // Over another screen the line pushes it down, and before it is measured the status bar is kept.
    assertEquals(withLine, connectionRoom(withLine, status, homeInFront = false))
    assertEquals(status, connectionRoom(0, status, homeInFront = false))
  }
}
