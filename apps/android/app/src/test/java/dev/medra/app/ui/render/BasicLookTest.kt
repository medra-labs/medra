package dev.medra.app.ui.render

import dev.medra.app.ui.render.basic.BasicLook
import dev.medra.app.ui.render.basic.sliderFillWidth
import dev.medra.app.ui.render.basic.sliderFraction
import dev.medra.app.ui.render.basic.sliderFractionAt
import dev.medra.app.ui.render.basic.sliderStep
import dev.medra.app.ui.render.basic.sliderValue
import org.junit.Assert.assertEquals
import org.junit.Test

class BasicLookTest {
  @Test fun fractionIsClampedAndFlatRangesSitAtTheStart() {
    assertEquals(0.5f, sliderFraction(15.0, 10.0, 20.0), 1e-6f)
    assertEquals(1f, sliderFraction(99.0, 10.0, 20.0), 0f)
    assertEquals(0f, sliderFraction(5.0, 5.0, 5.0), 0f)
  }

  @Test fun valueSnapsToTheStepWithoutFloatDust() {
    assertEquals(0.3, sliderValue(0.3f, 0.0, 1.0, 0.1), 1e-12)
    assertEquals(7.0, sliderValue(0.66f, 0.0, 10.0, 1.0), 0.0)
    assertEquals(20.0, sliderValue(2f, 10.0, 20.0, 1.0), 0.0)
  }

  @Test fun wideRangesMoveByWholesAndNarrowOnesByTenths() {
    val look = BasicLook()
    assertEquals(1.0, look.sliderStep(0.0, 100.0), 0.0)
    assertEquals(0.1, look.sliderStep(0.0, 1.0), 0.0)
  }

  @Test fun thumbStaysInsideTheTrackAtBothEnds() {
    assertEquals(0f, sliderFractionAt(2f, 200f, 20f), 0f)
    assertEquals(1f, sliderFractionAt(199f, 200f, 20f), 0f)
    assertEquals(0.5f, sliderFractionAt(100f, 200f, 20f), 1e-6f)
    assertEquals(20f, sliderFillWidth(0f, 200f, 20f), 0f)
    assertEquals(200f, sliderFillWidth(1f, 200f, 20f), 0f)
  }
}
