package dev.medra.app.ui.motion

import androidx.compose.ui.geometry.Rect
import dev.medra.app.settings.MotionSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenInPlaceTest {
  private val card = Rect(20f, 300f, 170f, 514f)
  private val sheet = Rect(0f, 36f, 400f, 800f)

  @Test fun `the shape starts as the card and ends as the sheet`() {
    assertEquals(card, lerpRect(card, sheet, 0f))
    assertEquals(sheet, lerpRect(card, sheet, 1f))
  }

  @Test fun `halfway the bounds are halfway`() {
    assertEquals(Rect(10f, 168f, 285f, 657f), lerpRect(card, sheet, 0.5f))
  }

  @Test fun `an overshoot never leaves the two ends`() {
    assertEquals(sheet, lerpRect(card, sheet, 1.4f))
    assertEquals(card, lerpRect(card, sheet, -0.2f))
  }

  @Test fun `a sheet leaves the strip at the top uncovered`() {
    assertEquals(Rect(0f, 36f, 400f, 800f), sheetBounds(400f, 800f, 36f))
  }

  @Test fun `a sheet rises from below and settles`() {
    assertEquals(764f, riseOffset(0f, 764f), 0f)
    assertEquals(382f, riseOffset(0.5f, 764f), 0f)
    assertEquals(0f, riseOffset(1f, 764f), 0f)
  }

  @Test fun `the blocks come in one after another and the last ends with the reveal`() {
    val n = 5
    val first = (0 until n).map { staggered(0.2f, it, n, 0.6f) }
    assertTrue(first.zipWithNext().all { (a, b) -> a >= b })
    assertEquals(1f, staggered(1f, n - 1, n, 0.6f), 1e-4f)
    assertEquals(0f, staggered(0f, 0, n, 0.6f), 0f)
    assertEquals(0f, staggered(0.2f, n - 1, n, 0.6f), 0f)
  }

  @Test fun `one block follows the reveal itself`() {
    assertEquals(0.3f, staggered(0.3f, 0, 1, 0.6f), 0f)
  }

  @Test fun `the edge of a wipe runs past the block so the last line clears it`() {
    assertEquals(0f, wipeFront(0f, 100f, 20f), 0f)
    assertEquals(120f, wipeFront(1f, 100f, 20f), 0f)
  }

  @Test fun `the content waits for the shape on opening and leaves before it on closing`() {
    val t = OpenMotion().timeline(MotionSettings())
    assertEquals(500, t.shapeOpen)
    assertTrue(t.contentDelay in 1 until t.shapeOpen)
    assertEquals(300, t.contentLeave + t.shapeFold)
    assertTrue(t.contentLeave < t.shapeFold)
  }

  @Test fun `with less motion every stage takes no time`() {
    val t = OpenMotion().timeline(MotionSettings().reducedIf(true))
    assertEquals(listOf(0, 0, 0, 0, 0), listOf(t.shapeOpen, t.contentDelay, t.contentOpen, t.contentLeave, t.shapeFold))
  }

  @Test fun `a page grows from the piece that was just tapped`() {
    val origins = OpenOrigins()
    origins.see(Origin("c1:0", card, 22f))
    origins.tap("c1:0", now = 1000)
    assertEquals(card, origins.takeTapped(maxAge = 1000, now = 1200)?.rect)
  }

  @Test fun `a tap is used once`() {
    val origins = OpenOrigins()
    origins.see(Origin("a", card, 0f))
    origins.tap("a", now = 0)
    assertNotNull(origins.takeTapped(1000, now = 10))
    assertNull(origins.takeTapped(1000, now = 20))
  }

  @Test fun `a stale tap does not say where a page comes from`() {
    val origins = OpenOrigins()
    origins.see(Origin("a", card, 0f))
    origins.tap("a", now = 0)
    assertNull(origins.takeTapped(maxAge = 1000, now = 5000))
  }

  @Test fun `the live place of a piece follows it`() {
    val origins = OpenOrigins()
    origins.see(Origin("a", card, 0f))
    origins.see(Origin("a", sheet, 0f))
    assertEquals(sheet, origins.live("a"))
    assertNull(origins.live("b"))
  }
}
