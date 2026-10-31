package dev.medra.app.ui.apps

import dev.medra.app.settings.AppsSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPageFrameTest {
  private val on = AppsSettings()
  private val off = AppsSettings(fullBleed = false)

  @Test fun everyKindOfPageIsFramedByTheOneRule() {
    // kind to its frame with full screen on, then off: header, floating, under the bars, buttons over the screen.
    val bleed = AppPageFrame(header = false, floatingActions = true, contentUnderBars = true, barOverContent = true, scrimInTheme = true, restsBelowControls = true, haloOverContent = true)
    val framed = AppPageFrame(header = true, floatingActions = false, contentUnderBars = false, barOverContent = false)
    val table = mapOf(
      AppPageKind.WholePart to (bleed.copy(scrimInTheme = false) to framed),
      AppPageKind.Pieces to (bleed to framed),
      AppPageKind.Loading to (bleed to framed),
      AppPageKind.Gone to (bleed to framed),
      AppPageKind.Unreachable to (bleed to framed),
      AppPageKind.PhoneDrawn to (AppPageFrame(false, false, false, true) to AppPageFrame(false, false, false, false)),
    )
    assertEquals(AppPageKind.entries.toSet(), table.keys)
    for ((kind, frames) in table) {
      assertEquals("$kind on", frames.first, appPageFrame(kind, on))
      assertEquals("$kind off", frames.second, appPageFrame(kind, off))
    }
  }

  @Test fun nothingSitsUnderTheFloatingButtonsAtRestAndTheyKeepTheirHalo() {
    // Every kind that floats the face and "…" starts its screen clear of them and keeps their halo for what scrolls under.
    AppPageKind.entries.map { appPageFrame(it, on) }.filter { it.floatingActions }.also { assertTrue(it.isNotEmpty()) }.forEach {
      assertTrue("$it rests below the controls", it.restsBelowControls)
      assertTrue("$it keeps the halo", it.haloOverContent)
    }
    // Where nothing floats, nothing makes room for it.
    AppPageKind.entries.map { appPageFrame(it, off) }.forEach { assertFalse(it.restsBelowControls) }
    assertFalse(appPageFrame(AppPageKind.PhoneDrawn, on).restsBelowControls)
  }

  @Test fun fullScreenIsTheDefault() {
    assertTrue(AppsSettings().fullBleed)
    AppPageKind.entries.forEach { assertFalse("$it has no header", appPageFrame(it).header) }
  }

  @Test fun theKindFollowsWhatThePageShows() {
    assertEquals(AppPageKind.PhoneDrawn, appPageKind(phoneDrawn = true, wholePart = false, hasScreen = false, gone = false, unreachable = false))
    assertEquals(AppPageKind.Gone, appPageKind(false, wholePart = true, hasScreen = true, gone = true, unreachable = false))
    assertEquals(AppPageKind.WholePart, appPageKind(false, wholePart = true, hasScreen = true, gone = false, unreachable = false))
    assertEquals(AppPageKind.Pieces, appPageKind(false, wholePart = false, hasScreen = true, gone = false, unreachable = true))
    assertEquals(AppPageKind.Unreachable, appPageKind(false, wholePart = false, hasScreen = false, gone = false, unreachable = true))
    assertEquals(AppPageKind.Loading, appPageKind(false, wholePart = false, hasScreen = false, gone = false, unreachable = false))
  }

  @Test fun aStripReadsLightOrDarkByItsMedian() {
    val sky = 0xFF3F8FDC.toInt()
    val white = 0xFFFFFFFF.toInt()
    val paper = 0xFFF7F7F5.toInt()
    val night = 0xFF0D1530.toInt()
    assertEquals(false, stripIsLight(IntArray(40) { sky }))
    assertEquals(false, stripIsLight(IntArray(40) { night }))
    assertEquals(true, stripIsLight(IntArray(40) { paper }))
    // A few white icons over the sky do not make it light.
    assertEquals(false, stripIsLight(IntArray(40) { if (it % 5 == 0) white else sky }))
    assertNull(stripIsLight(IntArray(0)))
  }
}
