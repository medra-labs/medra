package dev.medra.app.settings

import dev.medra.app.data.ThemeStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeModeTest {
  @Test
  fun systemFollowsThePhone() {
    assertTrue(ThemeMode.System.isDark(systemDark = true))
    assertFalse(ThemeMode.System.isDark(systemDark = false))
  }

  @Test
  fun lightAndDarkIgnoreThePhone() {
    assertFalse(ThemeMode.Light.isDark(systemDark = true))
    assertTrue(ThemeMode.Dark.isDark(systemDark = false))
  }

  @Test
  fun theDefaultFollowsThePhone() = assertEquals(ThemeMode.System, ThemeSettings().mode)

  @Test
  fun aStoredNameReadsBackAndAnythingElseIsNoChoice() {
    ThemeMode.entries.forEach { assertEquals(it, ThemeStore.parse(it.name)) }
    assertNull(ThemeStore.parse(null))
    assertNull(ThemeStore.parse("dark"))
  }
}
