package dev.medra.app.ui.feedback

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageRevealMathTest {
  private val look = FeedbackMotion()

  @Test fun oneGrainPerCellCoversTheBox() {
    val grid = grainGrid(100f, 50f, 4f)
    assertEquals(25, grid.cols)
    assertEquals(13, grid.rows)
    assertEquals(325, grid.count)
    assertEquals(2f, grid.targetX(0), 0f)
    assertEquals(6f, grid.targetX(1), 0f)
    assertEquals(2f, grid.targetY(24), 0f)
    assertEquals(6f, grid.targetY(25), 0f)
  }

  @Test fun theSeedsAreInsideTheBoxAndRepeatWithTheSameSeed() {
    val grid = grainGrid(80f, 80f, 8f)
    val a = grainSeeds(grid, 80f, 80f, look, Random(1))
    val b = grainSeeds(grid, 80f, 80f, look, Random(1))
    assertEquals(a, b)
    assertTrue(a.all { it.x in 0f..80f && it.y in 0f..80f && it.delay in 0f..500f && kotlin.math.abs(it.swirl) <= 30f })
  }

  @Test fun aGrainComesOutOfTheLightThenTravelsToItsCell() {
    val seed = GrainSeed(x = 10f, y = 90f, delay = 500f, swirl = 0f, tone = 0f)
    val start = grainFrame(seed, 50f, 50f, 4f, 0f, look)
    assertEquals(0f, start.alpha, 0f)
    assertEquals(10f, start.x, 0f)
    assertEquals(0f, start.progress, 0f)
    // Once it has emerged and not yet set off it is visible but still where it began.
    val emerged = grainFrame(seed, 50f, 50f, 4f, 350f, look)
    assertEquals(0.6f, emerged.alpha, 0.001f)
    assertEquals(10f, emerged.x, 0.001f)
    val arrived = grainFrame(seed, 50f, 50f, 4f, 3000f, look)
    assertEquals(50f, arrived.x, 0.001f)
    assertEquals(50f, arrived.y, 0.001f)
    assertEquals(4.6f, arrived.side, 0.001f)
    assertEquals(1f, arrived.alpha, 0.001f)
  }

  @Test fun aGrainThatSwirlsLeavesTheStraightLineAndComesBack() {
    val seed = GrainSeed(0f, 0f, 0f, swirl = 40f, tone = 0f)
    val mid = grainFrame(seed, 100f, 0f, 4f, 350f * 0.6f + 550f, look)
    assertTrue(mid.y != 0f)
    val end = grainFrame(seed, 100f, 0f, 4f, 5000f, look)
    assertEquals(100f, end.x, 0.001f)
    assertEquals(0f, end.y, 0.001f)
  }

  @Test fun theEaseStartsAtNothingAndEndsAtAll() {
    assertEquals(0f, easeInOutCubic(0f), 0f)
    assertEquals(0.5f, easeInOutCubic(0.5f), 0f)
    assertEquals(1f, easeInOutCubic(1f), 0.0001f)
  }

  @Test fun theCropTakesTheLargestCentredPieceOfTheBoxShape() {
    // A wide photo in a square box: the sides are cut.
    assertEquals(CoverCrop(250, 0, 500, 500), coverCrop(1000, 500, 10, 10))
    // A tall photo in a wide box: top and bottom.
    assertEquals(CoverCrop(0, 150, 300, 100), coverCrop(300, 400, 30, 10))
    // The same shape keeps everything.
    assertEquals(CoverCrop(0, 0, 100, 50), coverCrop(100, 50, 20, 10))
  }

  @Test fun theGrainsAreDrawnUntilThePictureIsInFocusOverThem() {
    assertTrue(grainsDrawn(0f, look))
    assertTrue(grainsDrawn(2499f, look))
    assertFalse(grainsDrawn(2500f, look))
  }
}

class BadgeTest {
  @Test fun aCountPastTheCapReadsWithAPlus() {
    assertEquals("7", badgeCountText(7, 99))
    assertEquals("99", badgeCountText(99, 99))
    assertEquals("99+", badgeCountText(100, 99))
    assertEquals("9+", badgeCountText(12, 9))
  }
}

class TimelineTest {
  @Test fun theLineRunsFromOneNodesEdgeToTheNextOnes() {
    // An entry 50 tall with its node 10 down and a radius of 6: from the node's lower edge to the next node's upper edge.
    assertEquals(16f to 54f, timelineLine(false, 50f, 10f, 6f))
  }

  @Test fun theLastEntryDrawsNoLine() {
    assertNull(timelineLine(true, 50f, 10f, 6f))
  }
}

class GlassTest {
  @Test fun theVeilIsWhiteInLightAndFaintInDark() {
    assertEquals(0.55f, glassVeil(dark = false, strong = false).alpha, 0.01f)
    assertEquals(0.08f, glassVeil(dark = true, strong = false).alpha, 0.01f)
    assertEquals(0.72f, glassVeil(dark = false, strong = true).alpha, 0.01f)
    assertEquals(0.55f, glassVeil(dark = true, strong = true).alpha, 0.01f)
  }
}

class ScrollIndicatorMathTest {
  @Test fun theLineKeepsItsRoomAtBothEnds() {
    val track = indicatorTrack(800f, 8f)
    assertEquals(784f, track, 0f)
    assertEquals(8f, indicatorTop(0f, track, 40f, 8f), 0f)
    assertEquals(8f + 744f, indicatorTop(1f, track, 40f, 8f), 0f)
    assertEquals(8f + 372f, indicatorTop(0.5f, track, 40f, 8f), 0f)
  }

  @Test fun aLineLongerThanItsTrackDoesNotMove() {
    assertEquals(8f, indicatorTop(1f, indicatorTrack(30f, 8f), 40f, 8f), 0f)
  }

  @Test fun draggingTheLineScrollsInProportion() {
    // The line can travel 744 of 784; dragging it all the way scrolls all the content.
    assertEquals(2000f, indicatorDragScroll(744f, 784f, 40f, 2000f), 0.001f)
    assertEquals(1000f, indicatorDragScroll(372f, 784f, 40f, 2000f), 0.001f)
    assertEquals(0f, indicatorDragScroll(50f, 30f, 40f, 2000f), 0f)
  }

  @Test fun onlyAScrollRightAfterATouchIsThePersons() {
    assertTrue(scrolledByHand(1000, 700, 600, touching = false))
    assertFalse(scrolledByHand(1500, 700, 600, touching = false))
    assertTrue(scrolledByHand(9000, 700, 600, touching = true))
  }
}
