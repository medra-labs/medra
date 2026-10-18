package dev.medra.app.ui.motion

import dev.medra.app.ui.home.homeAlpha
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoxToneTest {
  @Test fun `the box keeps the bar's tone while the content has not started`() {
    assertEquals(0f, boxTone(shape = 0.9f, elapsed = 0f, total = 500f), 0f)
  }

  @Test fun `the box reaches the screen's tone only once the wave is done`() {
    assertEquals(1f, boxTone(1f, 500f, 500f), 0f)
    assertTrue(boxTone(1f, 250f, 500f) < 1f)
  }

  @Test fun `closing, the tone follows the shape back to the bar`() {
    assertEquals(0.3f, boxTone(0.3f, 500f, 500f), 0f)
  }

  @Test fun `an empty wave does not divide by zero`() {
    assertEquals(0.5f, boxTone(0.5f, 0f, 0f), 0f)
  }

  @Test fun `the home never goes fully away while covered`() {
    assertEquals(0.55f, homeAlpha(0f), 0f)
    assertEquals(1f, homeAlpha(1f), 0f)
    assertEquals(1f, homeAlpha(3f), 0f)
  }
}
