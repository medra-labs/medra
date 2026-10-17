package dev.medra.app.ui.motion

import dev.medra.app.settings.MotionSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DataMotionTest {
  @Test fun aFigureCountsUpFromZeroAndLandsOnItself() {
    assertEquals("0", countedText(null, "82", 0f))
    assertEquals("41", countedText(null, "82", 0.5f))
    assertEquals("82%", countedText(null, "82%", 1f))
  }

  @Test fun everyNumberInATextMoves() {
    assertEquals("0h 00", countedText(null, "7h 05", 0f))
    assertEquals("7h 05", countedText(null, "7h 05", 1f))
  }

  @Test fun decimalsAndTheirSeparatorAreKept() {
    assertEquals("0.0", countedText(null, "7.5", 0f))
    assertEquals("3,8", countedText(null, "7,5", 0.5f))
  }

  @Test fun aNewFigureMovesFromTheOldOne() {
    assertEquals("15", countedText("10", "20", 0.5f))
    assertEquals("12", countedText("12", "12", 0.3f))
  }

  @Test fun aTextWithADifferentCountOfNumbersJustChanges() {
    assertEquals("7h 20", countedText("8", "7h 20", 0.2f))
    assertEquals("none", countedText(null, "none", 0.2f))
  }

  @Test fun theGapBetweenBarsIsAThirdOfThePiecesOwn() {
    assertEquals(30, dataStaggerMillis(MotionSettings()))
    assertEquals(0, dataStaggerMillis(MotionSettings().reducedIf(true)))
  }

  @Test fun aTouchLandsOnTheNearestPoint() {
    assertEquals(0, nearestIndex(-5f, 100f, 5))
    assertEquals(2, nearestIndex(50f, 100f, 5))
    assertEquals(4, nearestIndex(500f, 100f, 5))
    assertEquals(0, nearestIndex(40f, 100f, 1))
  }

  @Test fun theCurveNeverOvershootsAndStaysFlatOnAFlatRun() {
    val xs = floatArrayOf(0f, 1f, 2f, 3f)
    val flat = monotoneSlopes(xs, floatArrayOf(1f, 1f, 1f, 1f))
    assertTrue(flat.all { it == 0f })
    val peak = monotoneSlopes(xs, floatArrayOf(0f, 5f, 1f, 2f))
    assertEquals(0f, peak[1], 0f)
    val rising = monotoneSlopes(xs, floatArrayOf(0f, 1f, 9f, 10f))
    assertTrue(rising.all { it >= 0f })
  }
}
