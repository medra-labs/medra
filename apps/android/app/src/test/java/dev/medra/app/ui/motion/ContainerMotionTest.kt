package dev.medra.app.ui.motion

import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContainerMotionTest {
  private val look = ContainerMotion()

  @Test fun `a wave lasts one block plus a step for each block after the first`() {
    assertEquals(450, look.waveTotalMillis(1))
    assertEquals(450 + 40 * 2, look.waveTotalMillis(3))
  }

  @Test fun `past the cap the wave stops growing`() {
    assertEquals(look.waveTotalMillis(look.waveCap + 1), look.waveTotalMillis(40))
  }

  @Test fun `each block starts one step after the one before and all end with the wave`() {
    assertEquals(0f, look.waveAlpha(0f, 0), 0f)
    assertEquals(0f, look.waveAlpha(40f, 1), 0f)
    assertTrue(look.waveAlpha(100f, 0) > look.waveAlpha(100f, 1))
    val total = look.waveTotalMillis(3).toFloat()
    assertEquals(1f, look.waveAlpha(total, 2), 1e-5f)
    assertEquals(1f, look.waveAlpha(total + 500, 0), 0f)
  }

  @Test fun `a block is never ahead of its turn`() {
    (0 until 5).forEach { assertEquals(0f, look.waveAlpha(look.waveStepMillis * it.toFloat(), it), 0f) }
  }

  @Test fun `the bar's words fade over the first share of the journey`() {
    assertEquals(0f, fadeOverShare(0f, 0.2f), 0f)
    assertEquals(0.5f, fadeOverShare(0.1f, 0.2f), 1e-6f)
    assertEquals(1f, fadeOverShare(0.7f, 0.2f), 0f)
    assertEquals(1f, fadeOverShare(0f, 0f), 0f)
  }

  private val window = Rect(0f, 0f, 400f, 800f)
  private val button = Rect(340f, 20f, 380f, 60f)

  @Test fun `a menu at the right edge lines up with the button's right edge and opens down from its top`() {
    val r = popoverPlacement(button, 240f, 160f, window, 16f, PopoverAlign.End)
    assertEquals(Rect(140f, 20f, 380f, 180f), r)
  }

  @Test fun `a menu at the start lines up with the button's left edge`() {
    val r = popoverPlacement(Rect(20f, 20f, 60f, 60f), 240f, 100f, window, 16f, PopoverAlign.Start)
    assertEquals(20f, r.left, 0f)
  }

  @Test fun `the menu keeps the screen's margin on both sides`() {
    val left = popoverPlacement(Rect(2f, 20f, 42f, 60f), 240f, 100f, window, 16f, PopoverAlign.Start)
    assertEquals(16f, left.left, 0f)
    val right = popoverPlacement(Rect(358f, 20f, 398f, 60f), 240f, 100f, window, 16f, PopoverAlign.Start)
    assertEquals(400f - 16f - 240f, right.left, 0f)
  }

  @Test fun `with no room below and more above it opens upwards from the button's bottom`() {
    val low = Rect(340f, 700f, 380f, 740f)
    val r = popoverPlacement(low, 240f, 300f, window, 16f, PopoverAlign.End)
    assertEquals(740f, r.bottom, 0f)
    assertEquals(300f, r.height, 0f)
  }

  @Test fun `a menu taller than any room is cut to the room and never leaves the window`() {
    val r = popoverPlacement(button, 240f, 5000f, window, 16f, PopoverAlign.End)
    assertTrue(r.bottom <= 800f - 16f)
    assertTrue(r.top >= 0f)
  }

  @Test fun `the chat starts on the home's bar, in its own coordinates`() {
    val start = chatStart(Rect(24f, 400f, 376f, 452f), Offset(0f, 100f), 400f, 700f, 52f, 12f)
    assertEquals(Rect(24f, 300f, 376f, 352f), start)
  }

  @Test fun `with no bar to grow from it starts as a bar-sized strip at the bottom`() {
    val start = chatStart(null, Offset.Zero, 400f, 700f, 52f, 12f)
    assertEquals(Rect(12f, 636f, 388f, 688f), start)
  }

  @Test fun `the chat's blocks wait for the wave, and leave together`() {
    val shape = mutableFloatStateOf(1f)
    val elapsed = mutableFloatStateOf(0f)
    val out = mutableFloatStateOf(1f)
    val state = MorphState(shape, elapsed, out, look)
    assertEquals(0f, state.alpha(0), 0f)
    elapsed.floatValue = look.waveTotalMillis(3).toFloat()
    assertEquals(1f, state.alpha(2), 1e-5f)
    out.floatValue = 0.5f
    assertEquals(0.5f, state.alpha(2), 1e-5f)
    out.floatValue = 0f
    assertEquals(0f, state.alpha(0), 0f)
  }

  @Test fun `the curves are elastic-ui's own`() {
    assertEquals(0f, EaseEmphasized.transform(0f), 0f)
    assertEquals(1f, EaseEmphasized.transform(1f), 0f)
    // Emphasized is quick to start: a tenth of the time covers most of the way.
    assertTrue(EaseEmphasized.transform(0.1f) > 0.4f)
    // Soft is CSS `ease`, the library's way for content to come into focus.
    assertEquals(0.8f, EaseSoft.transform(0.5f), 0.02f)
  }
}
