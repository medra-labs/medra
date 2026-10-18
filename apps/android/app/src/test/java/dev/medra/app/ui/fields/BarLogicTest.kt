package dev.medra.app.ui.fields

import dev.medra.app.settings.MotionSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BarLogicTest {
  @Test fun `the button lets touches through to the mic and the text unless it can act`() {
    assertFalse(buttonTakesTouch(active = false, ready = false, working = false))
    assertFalse(buttonTakesTouch(active = true, ready = false, working = false))
    assertTrue(buttonTakesTouch(active = true, ready = true, working = false))
    assertTrue(buttonTakesTouch(active = true, ready = false, working = true))
  }

  @Test fun `the button pulls out while writing, written or answering, and tucks in otherwise`() {
    assertFalse(barActive(focused = false, ready = false, responding = false))
    assertTrue(barActive(focused = true, ready = false, responding = false))
    assertTrue(barActive(focused = false, ready = true, responding = false))
    assertTrue(barActive(focused = false, ready = false, responding = true))
  }

  @Test fun `send needs words, stop needs an answer on its way`() {
    assertFalse(sendEnabled(ready = false, responding = false))
    assertTrue(sendEnabled(ready = true, responding = false))
    assertTrue(sendEnabled(ready = false, responding = true))
  }

  @Test fun `the pill gives up the room of the button and its gap as it pulls out`() {
    assertEquals(0f, dropInset(0f, 52f, 8f), 0f)
    assertEquals(60f, dropInset(1f, 52f, 8f), 0f)
    assertEquals(30f, dropInset(0.5f, 52f, 8f), 0f)
  }

  @Test fun `the button rests tucked into the pill and ends in place`() {
    assertEquals(-4f, dropShift(0f, 4f), 0f)
    assertEquals(0f, dropShift(1f, 4f), 0f)
  }

  @Test fun `shift and enter starts a line, enter alone sends`() {
    assertTrue(sendsOnEnter(shift = false))
    assertFalse(sendsOnEnter(shift = true))
  }

  @Test fun `what was heard follows what was written`() {
    assertEquals("hello", withDictation("", "hello"))
    assertEquals("hello world", withDictation("hello ", " world "))
    assertEquals("kept", withDictation("kept", null))
    assertEquals("kept", withDictation("kept", "  "))
  }

  @Test fun `a search with a query stays open, an empty one folds`() {
    assertTrue(searchFoldsOnBlur(""))
    assertFalse(searchFoldsOnBlur("rain"))
  }

  @Test fun `escape clears first and releases after`() {
    assertEquals(EscapeStep.Clear, searchEscape("rain"))
    assertEquals(EscapeStep.Release, searchEscape(""))
  }

  @Test fun `the liquid cut keeps the middle of a blurred edge and drops the far tail`() {
    assertEquals(1f, cutAlpha(0.5f), 0f)
    assertEquals(0f, cutAlpha(0.45f), 0f)
    assertEquals(0f, cutAlpha(0f), 0f)
    assertEquals(1f, cutAlpha(1f), 0f)
  }

  @Test fun `the liquid matrix paints the fill colour and cuts the alpha`() {
    val m = liquidMatrix(0xFF336699.toInt())
    assertEquals(0x33.toFloat(), m[4], 0f)
    assertEquals(0x66.toFloat(), m[9], 0f)
    assertEquals(0x99.toFloat(), m[14], 0f)
    assertEquals(20f, m[18], 0f)
    assertEquals(-9f * 255f, m[19], 0f)
  }

  @Test fun `the times are elastic-ui's and fall to zero with less motion`() {
    val s = FieldSettings()
    assertEquals(500, s.millis(s.pullMillis, MotionSettings()))
    assertEquals(350, s.millis(s.searchOpenMillis, MotionSettings()))
    assertEquals(0, s.millis(s.pullMillis, MotionSettings().reducedIf(true)))
  }

  @Test fun `the curves start at zero and end at one`() {
    for (ease in listOf(GlideEase, SoftEase, EmphasizedEase)) {
      assertEquals(0f, ease.transform(0f), 0.0001f)
      assertEquals(1f, ease.transform(1f), 0.0001f)
    }
  }
}
