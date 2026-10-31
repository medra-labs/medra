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
    // kind to its frame with full screen on, then off: header, the face floating, under the bars, the home line over the screen.
    val bleed = AppPageFrame(header = false, floatingFace = true, contentUnderBars = true, lineOverContent = true, topFade = true, restsBelowControls = true)
    val framed = AppPageFrame(header = true, floatingFace = false, contentUnderBars = false, lineOverContent = false)
    val table = mapOf(
      AppPageKind.WholePart to (bleed.copy(topFade = false) to framed),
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

  @Test fun nothingSitsUnderTheFloatingFaceAtRest() {
    // Every kind that floats the face starts its screen clear of it, and is told the one corner it takes.
    AppPageKind.entries.map { appPageFrame(it, on) }.filter { it.floatingFace }.also { assertTrue(it.isNotEmpty()) }.forEach {
      assertTrue("$it rests below the face", it.restsBelowControls)
      assertEquals(FaceCorner(end = 56f, height = 56f), faceCorner(it, on))
    }
    // Where nothing floats, nothing makes room for it.
    AppPageKind.entries.map { appPageFrame(it, off) }.forEach { assertFalse(it.restsBelowControls); assertEquals(FaceCorner(), faceCorner(it, off)) }
    assertFalse(appPageFrame(AppPageKind.PhoneDrawn, on).restsBelowControls)
    assertEquals(FaceCorner(), faceCorner(appPageFrame(AppPageKind.PhoneDrawn, on), on))
  }

  @Test fun theFaceTakesOneCornerWhereTheSettingsPutIt() {
    // One face, as wide as its button and its gap from the side, as tall as the button with its gap above and below.
    val start = AppsSettings(floatingAtStart = true, floatingSideDp = 12, floatingTopDp = 6)
    assertEquals(FaceCorner(start = 60f, height = 60f), faceCorner(appPageFrame(AppPageKind.WholePart, start), start))
    assertEquals(FaceCorner(end = 56f, height = 56f), faceCorner(appPageFrame(AppPageKind.Pieces, on), on))
  }

  @Test fun everyPageHasTheHomeLineAndNoOtherBar() {
    // Medra's chrome inside an app is the home line and the face: the line is over every full-screen page, the Despertador
    // included, and in a strip of its own when full screen is off.
    AppPageKind.entries.forEach { assertTrue("$it has the line over it", appPageFrame(it, on).lineOverContent) }
    AppPageKind.entries.forEach { assertFalse("$it has the line in a strip", appPageFrame(it, off).lineOverContent) }
    // The Despertador's own header holds its actions in that corner: no face floats over it.
    assertFalse(appPageFrame(AppPageKind.PhoneDrawn, on).floatingFace)
    assertFalse(appPageFrame(AppPageKind.PhoneDrawn, off).header)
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
