package dev.medra.app.ui.render.rich

import org.junit.Assert.assertEquals
import org.junit.Test

class RichLookTest {
  @Test fun theDotFollowsTheFirstCardInView() {
    assertEquals(0, activeDot(0, true, 5))
    assertEquals(2, activeDot(2, true, 5))
  }

  @Test fun theLastDotLightsWhenTheRowCannotGoFurther() {
    assertEquals(4, activeDot(3, false, 5))
  }

  @Test fun anEmptyRowHasNoDotToLight() {
    assertEquals(0, activeDot(0, false, 0))
  }

  @Test fun onlyTheCardsNotChosenDim() {
    assertEquals(1f, cardAlpha(1, -1, 0.55f), 0f)
    assertEquals(1f, cardAlpha(1, 1, 0.55f), 0f)
    assertEquals(0.55f, cardAlpha(0, 1, 0.55f), 0f)
  }

  @Test fun aDropFadesInHoldsAndFadesOut() {
    assertEquals(0f, dropAlpha(0f), 0f)
    assertEquals(1f, dropAlpha(0.5f), 0f)
    assertEquals(0f, dropAlpha(1f), 0f)
  }

  @Test fun aDropsPhaseWrapsAroundTheTurn() {
    assertEquals(0.25f, dropPhase(0.75f, 0.5f), 1e-6f)
    assertEquals(0.3f, dropPhase(0.3f, 0f), 1e-6f)
  }

  @Test fun theStatusLineIsGoneOnceTheContentArrivesAndOnTheWayOut() {
    assertEquals(1f, sheetStatusAlpha(0f, false), 0f)
    assertEquals(0f, sheetStatusAlpha(0.4f, false), 0f)
    assertEquals(0f, sheetStatusAlpha(0f, true), 0f)
  }
}
