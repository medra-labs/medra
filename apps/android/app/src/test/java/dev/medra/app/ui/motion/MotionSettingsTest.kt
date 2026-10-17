package dev.medra.app.ui.motion

import dev.medra.app.settings.MotionSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionSettingsTest {
  @Test fun `the defaults follow the design language`() {
    val m = MotionSettings()
    assertEquals(500, m.openMillis)
    assertEquals(300, m.closeMillis)
    assertFalse(m.reduced)
  }

  @Test fun `less motion turns every duration to zero`() {
    val m = MotionSettings().reducedIf(true)
    assertEquals(listOf(0, 0, 0, 0, 0, 0), listOf(m.openMillis, m.closeMillis, m.pressMillis, m.wipeMillis, m.staggerMillis, m.wordMillis))
    assertTrue(m.reduced)
  }

  @Test fun `the settings are kept when motion is not reduced`() {
    assertEquals(MotionSettings(), MotionSettings().reducedIf(false))
  }

  @Test fun `the curve starts quick and lands long`() {
    assertEquals(0f, MedraEase.transform(0f), 0.0001f)
    assertEquals(1f, MedraEase.transform(1f), 0.0001f)
    assertTrue(MedraEase.transform(0.25f) > 0.5f) // already more than half way a quarter of the time in
  }
}
