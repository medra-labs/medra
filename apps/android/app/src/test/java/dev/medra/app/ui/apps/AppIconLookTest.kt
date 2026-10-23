package dev.medra.app.ui.apps

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import dev.medra.app.data.AppHue
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.settings.AppsSettings
import dev.medra.app.ui.home.AppIconLook
import dev.medra.app.ui.home.HomeLook
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The one rule for an app icon's look, over the table of looks and themes (docs/DECISIONS.md, "The app icon's look is a
 * choice in Personalizar"): the home, the drawer and the app's header all draw with it through [MiniAppIcon].
 */
class AppIconLookTest {
  private val hue = AppHue(0xFF4A9BD1, 0xFF6DB3E3)
  private val neutral = Color(0xFFE5E7EB)
  private val ink = Color(0xFF111827)
  private val surface = Color(0xFFFAFAFA)
  private val settings = AppsSettings()

  /** For each look and theme: the tile and the glyph it must give. */
  private val table = mapOf(
    (AppIconLook.Neutral to false) to AppIconPaint(neutral, ink),
    (AppIconLook.Neutral to true) to AppIconPaint(neutral, ink),
    (AppIconLook.Tile to false) to AppIconPaint(Color(hue.light), Color.White),
    (AppIconLook.Tile to true) to AppIconPaint(Color(hue.light), Color.White),
    (AppIconLook.Tint to false) to AppIconPaint(lerp(surface, Color(hue.light), settings.iconTintLight), Color(hue.light)),
    (AppIconLook.Tint to true) to AppIconPaint(lerp(surface, Color(hue.dark), settings.iconTintDark), Color(hue.dark)),
  )

  @Test
  fun everyLookInEveryThemeIsInTheTable() = assertEquals(AppIconLook.entries.flatMap { listOf(it to false, it to true) }.toSet(), table.keys)

  @Test
  fun eachLookGivesItsTileAndGlyph() {
    for ((key, paint) in table) assertEquals(key.toString(), paint, appIconPaint(key.first, hue, key.second, neutral, ink, surface, settings))
  }

  @Test
  fun anAppWithNoColourIsNeutralInEveryLook() {
    for (look in AppIconLook.entries) assertEquals(look.name, AppIconPaint(neutral, ink), appIconPaint(look, null, false, neutral, ink, surface, settings))
  }

  @Test
  fun theDefaultIsTheNeutralCircleAndTheColourComesFromTheServer() {
    assertEquals(AppIconLook.Neutral, HomeLook().appIcons)
    val app = MedraAppsClient.app(Json.parseToJsonElement("""{"id": "agua", "name": "Agua", "icon": "glass-water", "color": {"name": "blue", "light": "#4a9bd1", "dark": "#6db3e3"}}""").jsonObject)
    assertEquals(hue, app.hue)
  }
}
