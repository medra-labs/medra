package dev.medra.app.ui.home

import dev.medra.app.ui.render.sandbox.SandboxDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedLookTest {
  @Test
  fun theDefaultLookIsOfferedAsValuesAndHasNoTint() {
    val css = HomeLook().sharedCss()
    assertTrue(css.contains("--medra-icon-style: default"))
    assertTrue(css.contains("--medra-labels: 1"))
    assertTrue(css.contains("--medra-large-icons: 0"))
    assertTrue(css.contains("--medra-wallpaper: plain"))
    assertFalse(css.contains("--medra-icon-tint"))
  }

  @Test
  fun everyKindOfStyleAndWallpaperIsNamed() {
    for (style in IconStyle.entries) assertTrue(HomeLook(iconStyle = style).sharedCss().contains("--medra-icon-style: ${style.name.lowercase()}"))
    for (wallpaper in Wallpaper.entries) assertTrue(HomeLook(wallpaper = wallpaper).sharedCss().contains("--medra-wallpaper: ${wallpaper.name.lowercase()}"))
  }

  @Test
  fun aTintIsWrittenAsSixHexDigitsWithoutItsAlpha() {
    val css = HomeLook(iconStyle = IconStyle.Tinted, tint = 0xFF7C5CF0, labels = false, largeIcons = true).sharedCss()
    assertTrue(css.contains("--medra-icon-tint: #7c5cf0"))
    assertTrue(css.contains("--medra-labels: 0"))
    assertTrue(css.contains("--medra-large-icons: 1"))
  }

  @Test
  fun theSharedLookFollowsTheHomeAndReachesAPartAfterTheStylesheet() {
    SharedLook.set(HomeLook(iconStyle = IconStyle.Clear))
    val lookCss = SharedLook.css.value
    assertTrue(lookCss.contains("--medra-icon-style: clear"))
    val page = SandboxDocument.wrap("<style>{{css}}</style>", "BASE", "", "", dark = false, reduced = false, lang = "es", granted = emptyList(), lookCss = lookCss)
    assertTrue(page.indexOf("BASE") < page.indexOf("--medra-icon-style"))
    assertEquals(page, SandboxDocument.wrap("<style>{{css}}</style>", "BASE", "", "", false, false, "es", emptyList(), null, lookCss))
  }
}
