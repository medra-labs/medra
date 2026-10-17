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
}
