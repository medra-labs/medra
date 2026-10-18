package dev.medra.app.ui.feedback

import dev.medra.app.settings.MotionSettings
import dev.medra.app.ui.motion.ContainerMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MorphPlanTest {
  @Test fun theLettersTwoWordsShareTravelAndTheRestComeAndGo() {
    val plan = morphPlan("Save", "Saved")
    assertEquals(4, plan.count { it.kind == GlyphKind.Shared })
    assertEquals(1, plan.count { it.kind == GlyphKind.Arriving })
    assertEquals(0, plan.count { it.kind == GlyphKind.Leaving })
    // Each shared letter keeps its own place in the old text.
    assertEquals((0..3).toList(), plan.filter { it.kind == GlyphKind.Shared }.map { it.oldAt }.sorted())
  }

  @Test fun anAnagramRearrangesInsteadOfLeaving() {
    val plan = morphPlan("listen", "silent")
    assertTrue(plan.all { it.kind == GlyphKind.Shared })
    assertEquals(6, plan.size)
  }

  @Test fun repeatedLettersAreTakenOneByOne() {
    val plan = morphPlan("aa", "a")
    assertEquals(1, plan.count { it.kind == GlyphKind.Shared })
    assertEquals(1, plan.count { it.kind == GlyphKind.Leaving })
  }

  @Test fun aDigitThatChangesRollsUpWhenTheNumberGrows() {
    val plan = morphPlan("3", "4")
    val leaving = plan.single { it.kind == GlyphKind.Leaving }
    val arriving = plan.single { it.kind == GlyphKind.Arriving }
    assertEquals(1, leaving.roll)
    assertEquals(1, arriving.roll)
  }

  @Test fun numbersAreMatchedByPlaceValue() {
    // 24 -> 8: the units roll down, the tens go.
    val plan = morphPlan("All (24)", "All (8)")
    val rolled = plan.filter { it.roll != 0 }
    assertEquals(2, rolled.size)
    assertTrue(rolled.all { it.roll == -1 })
    // The 2 leaves with no partner; "All (" and ")" stay.
    assertEquals(1, plan.count { it.kind == GlyphKind.Leaving && it.roll == 0 && it.oldAt == 5 })
    assertEquals(6, plan.count { it.kind == GlyphKind.Shared })
  }

  @Test fun aDigitThatStaysIsSharedNotRolled() {
    val plan = morphPlan("12", "13")
    assertEquals(1, plan.count { it.kind == GlyphKind.Shared })
    assertEquals(2, plan.count { it.roll != 0 })
  }

  @Test fun emptyTextsTurnIntoPureArrivalsAndDepartures() {
    assertEquals(listOf(GlyphKind.Arriving, GlyphKind.Arriving), morphPlan("", "ab").map { it.kind })
    assertEquals(listOf(GlyphKind.Leaving), morphPlan("a", "").map { it.kind })
  }

  @Test fun aLetterThatArrivesWaitsForOthersToClearRoom() {
    assertEquals(0f, glyphFrame(GlyphKind.Arriving, 0, 0.35f).alpha, 0f)
    assertEquals(1f, glyphFrame(GlyphKind.Arriving, 0, 1f).alpha, 0f)
    assertEquals(0f, glyphFrame(GlyphKind.Leaving, 0, 0.5f).alpha, 0f)
    assertEquals(1f, glyphFrame(GlyphKind.Leaving, 0, 0f).alpha, 0f)
  }

  @Test fun aSharedLetterTravelsFromNothingToAll() {
    assertEquals(0f, glyphFrame(GlyphKind.Shared, 0, 0f).travel, 0f)
    assertEquals(1f, glyphFrame(GlyphKind.Shared, 0, 1f).travel, 0f)
    assertEquals(1f, glyphFrame(GlyphKind.Shared, 0, 0.4f).alpha, 0f)
  }

  @Test fun rollingDigitsMoveAHalfLineInOppositeDirections() {
    assertEquals(-0.5f, glyphFrame(GlyphKind.Leaving, 1, 0.5f).lift, 0f)
    assertEquals(0.5f, glyphFrame(GlyphKind.Arriving, 1, 0f).lift, 0f)
    assertEquals(0f, glyphFrame(GlyphKind.Arriving, 1, 1f).lift, 0f)
  }
}

class SheenTest {
  @Test fun theBandEntersFromTheLeftAndLeavesThroughTheRight() {
    val (s0, p0, e0) = sheenBand(0f, 100f)
    // At the start the whole band is before the line.
    assertEquals(-50f, s0, 0.001f)
    assertEquals(-25f, p0, 0.001f)
    assertEquals(0f, e0, 0.001f)
    val (s1, _, e1) = sheenBand(1f, 100f)
    assertEquals(175f, s1, 0.001f)
    assertEquals(225f, e1, 0.001f)
  }

  @Test fun theBandIsAHalfLineWideAtItsPeak() {
    val (s, p, e) = sheenBand(0.5f, 200f)
    assertEquals(100f, e - s, 0.001f)
    assertEquals(50f, p - s, 0.001f)
  }

  @Test fun aStatusWithADelayWaitsAndOneWithoutDoesNot() {
    assertTrue(statusWaits(300))
    assertFalse(statusWaits(0))
  }
}

class SkeletonTest {
  @Test fun theBandCrossesFromBeforeTheBlockToAfterIt() {
    assertEquals(-80f, skeletonBandStart(0f, 80f), 0f)
    assertEquals(0f, skeletonBandStart(0.5f, 80f), 0f)
    assertEquals(80f, skeletonBandStart(1f, 80f), 0f)
  }

  @Test fun aShortWaitShowsNoPlaceholder() {
    assertFalse(skeletonShows(true, 120, 300))
    assertTrue(skeletonShows(true, 300, 300))
    assertFalse(skeletonShows(false, 900, 300))
  }

  @Test fun theLastLineOfAParagraphIsShorter() {
    assertEquals(1f, skeletonLineShare(0, 3), 0f)
    assertEquals(0.6f, skeletonLineShare(2, 3), 0f)
    assertEquals(1f, skeletonLineShare(0, 1), 0f)
  }
}

class ListPlanTest {
  private val timing = listTiming(FeedbackMotion(), ContainerMotion(), MotionSettings())

  @Test fun theListTakesItsWaveFromTheContainerMotionAndItsFoldFromTheClosingTime() {
    assertEquals(450, timing.appearMillis)
    assertEquals(40, timing.waveStepMillis)
    assertEquals(7, timing.waveMaxIndex)
    assertEquals(300, timing.foldMillis)
    val slower = listTiming(FeedbackMotion(), ContainerMotion(waveItemMillis = 600, waveStepMillis = 50, waveCap = 5), MotionSettings(closeMillis = 200))
    assertEquals(600, slower.appearMillis)
    assertEquals(50, slower.waveStepMillis)
    assertEquals(4, slower.waveMaxIndex)
    assertEquals(200, slower.foldMillis)
  }
  @Test fun itemsMovingTheSameWaySlide() {
    assertEquals(Travel.Slide, travelOf(listOf(40f, 40f, 0f)))
    assertEquals(Travel.Slide, travelOf(listOf(-40f, -40f)))
  }

  @Test fun itemsCrossingEachOtherWave() {
    assertEquals(Travel.Wave, travelOf(listOf(40f, -40f)))
  }

  @Test fun lessThanAHalfPixelIsNotAMove() {
    assertEquals(Travel.None, travelOf(listOf(0.4f, -0.3f, 0f)))
    assertEquals(Travel.None, travelOf(emptyList()))
  }

  @Test fun aSlideStartsAtItsOldPlaceAndEndsAtTheNewOne() {
    assertEquals(60f, slideOffset(60f, 0f, 450), 0f)
    assertEquals(0f, slideOffset(60f, 450f, 450), 0f)
    assertTrue(slideOffset(60f, 100f, 450) in 1f..59f)
    assertEquals(0f, slideOffset(60f, 100f, 0), 0f)
  }

  @Test fun aWaveFadesOutWhereItWasThenComesIntoFocusInOrder() {
    assertEquals(1f, waveAlpha(0f, 0, 160, 450, 40, 7), 0f)
    assertEquals(0f, waveAlpha(160f, 0, 160, 450, 40, 7), 0f)
    // The third item starts 80 ms after the first.
    assertEquals(0f, waveAlpha(160f + 80f, 2, 160, 450, 40, 7), 0f)
    assertTrue(waveAlpha(160f + 80f + 225f, 2, 160, 450, 40, 7) in 0.1f..0.99f)
    assertEquals(1f, waveAlpha(160f + 80f + 450f, 2, 160, 450, 40, 7), 0f)
    // None waits past the eighth.
    assertEquals(waveAlpha(1000f, 7, 160, 450, 40, 7), waveAlpha(1000f, 20, 160, 450, 40, 7), 0f)
    assertEquals(40f * 7, timing.waveDelay(99).toFloat(), 0f)
  }

  @Test fun aWaveItemIsHeldWhereItWasWhileItFades() {
    assertEquals(70f, waveOffset(70f, 100f, 160), 0f)
    assertEquals(0f, waveOffset(70f, 160f, 160), 0f)
  }

  @Test fun leaversKeepTheirPlaceInTheOrder() {
    assertEquals(listOf("a", "b", "c"), mergeKeys(listOf("a", "b", "c"), listOf("a", "b", "c")))
    assertEquals(listOf("a", "b", "c"), mergeKeys(listOf("a", "b", "c"), listOf("a", "c")))
    assertEquals(listOf("b", "a"), mergeKeys(listOf("b", "a"), listOf("a")))
    assertEquals(listOf("x", "a", "n"), mergeKeys(listOf("x", "a"), listOf("a", "n")))
  }

  @Test fun anItemThatIsNewGoesWhereTheListPutsIt() {
    assertEquals(listOf("n", "a", "b"), mergeKeys(listOf("a", "b"), listOf("n", "a", "b")))
    assertEquals(listOf("a", "n", "b"), mergeKeys(listOf("a", "b"), listOf("a", "n", "b")))
  }

  @Test fun aLeaverFirstInTheListStaysFirst() {
    assertEquals(listOf("x", "a"), mergeKeys(listOf("x", "a"), listOf("a")))
  }

  @Test fun onlyAChangedOrderIsAReorder() {
    assertFalse(reordered(listOf("a", "b", "c"), listOf("a", "c")))
    assertFalse(reordered(listOf("a", "b"), listOf("n", "a", "b")))
    assertTrue(reordered(listOf("a", "b", "c"), listOf("c", "a", "b")))
  }

  @Test fun aWholeNewSetIsAWaveAndALateItemWaitsForRoom() {
    val look = timing
    assertEquals(80, look.enterDelay(2, wave = true, removed = false, collapse = true))
    assertEquals(300, look.enterDelay(0, wave = false, removed = false, collapse = true))
    assertEquals(160 + 300 + 300, look.enterDelay(0, wave = false, removed = true, collapse = true))
    assertEquals(160 + 300, look.enterDelay(0, wave = false, removed = true, collapse = false))
  }

  @Test fun theChoreographyOutlastsEveryItsParts() {
    assertEquals(160 + 450 + 7 * 40, timing.choreographyMillis())
  }
}
