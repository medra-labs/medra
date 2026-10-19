package dev.medra.app.settings

import dev.medra.app.ui.home.HomeLook
import dev.medra.app.ui.home.Wallpaper
import dev.medra.app.ui.home.decodeLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperSettingsTest {
  private val settings = WallpaperSettings()

  @Test
  fun `the wallpapers Jose chose are offered in his order`() {
    assertEquals(listOf("boreal", "ocean", "mesh", "silk", "mist"), settings.presets.map { it.id })
    assertEquals("Aurora boreal", settings.presets.first().name("es"))
    assertEquals("Northern lights", settings.presets.first().name("fr"))
  }

  @Test
  fun `a wallpaper that is no longer offered falls back to the first`() {
    assertEquals("boreal", settings.preset("fire-sea")?.id)
    assertEquals("mist", settings.preset("mist")?.id)
  }

  @Test
  fun `every wallpaper has four colours in each look, and a short list repeats its last`() {
    settings.presets.forEach { p ->
      assertEquals(4, p.dark.size)
      assertEquals(4, p.light.size)
    }
    val short = WallpaperPreset("x", mapOf("en" to "X"), WallpaperKind.Mesh, dark = listOf(1L, 2L), light = listOf(3L))
    assertEquals(listOf(1L, 2L, 2L, 2L), short.colors(dark = true))
    assertEquals(listOf(3L, 3L, 3L, 3L), short.colors(dark = false))
  }

  @Test
  fun `no wallpaper is violet, which is for agents`() {
    settings.presets.flatMap { it.dark + it.light }.forEach { argb ->
      val (h, s) = hueAndChroma(argb)
      assertFalse("#%06X is violet".format(argb and 0xFFFFFF), s > 0.12f && h in 250f..300f)
    }
  }

  @Test
  fun `a home kept with the old grey aurora opens with a drawn wallpaper`() {
    val text = """{"version":2,"pages":[],"dock":[],"known":[],"look":{"wallpaper":"Aurora"}}"""
    val look = decodeLayout(text, HomeSettings())?.look
    assertEquals(Wallpaper.Drawn, look?.wallpaper)
    assertEquals(HomeLook().preset, look?.preset)
    assertTrue(HomeSettings().wallpapers.presets.any { it.id == HomeLook().preset })
  }

  private fun hueAndChroma(argb: Long): Pair<Float, Float> {
    val r = ((argb shr 16) and 0xFF) / 255f
    val g = ((argb shr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val d = max - min
    if (d == 0f) return 0f to 0f
    val h = when (max) {
      r -> 60f * (((g - b) / d) % 6f)
      g -> 60f * ((b - r) / d + 2f)
      else -> 60f * ((r - g) / d + 4f)
    }.let { if (it < 0f) it + 360f else it }
    // Chroma, not HSV saturation: a near-black ground with a trace of hue is not a colour anyone reads.
    return h to d
  }
}
