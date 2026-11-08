package dev.medra.app.phone

import android.content.ComponentName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which widget a name means, and what needs Medra in front. */
class WidgetActionsTest {
  private fun w(app: String, widget: String) = OfferedWidget(app, widget, ComponentName("p.$app".lowercase().replace(' ', '.'), "W$widget"), 4, 2)
  private val offered = listOf(w("Spotify", "Player"), w("Spotify", "Queue"), w("Google Maps", "Traffic"), w("Google Calendar", "Agenda"), w("Calendario", "Mes"))

  @Test
  fun `an app with one widget is that widget, and one with several asks which`() {
    assertEquals(WidgetMatch.One(offered[2]), matchWidget(offered, "maps", null))
    assertEquals(WidgetMatch.Several(listOf("Player", "Queue")), matchWidget(offered, "Spotify", null))
  }

  @Test
  fun `a widget's name picks it, ignoring case, and one that is not there lists what is`() {
    assertEquals(WidgetMatch.One(offered[1]), matchWidget(offered, "spotify", "QUEUE"))
    assertEquals(WidgetMatch.None(listOf("Player", "Queue")), matchWidget(offered, "Spotify", "podcasts"))
  }

  @Test
  fun `an app that is not installed says which are, and several apps are never guessed`() {
    val none = matchWidget(offered, "tiktok", null) as WidgetMatch.None
    assertTrue("Spotify" in none.candidates)
    assertEquals(WidgetMatch.Several(listOf("Google Maps", "Google Calendar")), matchWidget(offered, "google", null))
  }

  @Test
  fun `a whole name wins over names that only contain it, and accents do not matter`() {
    assertEquals(WidgetMatch.One(offered[4]), matchWidget(offered + w("Calendario Lunar", "Fase"), "CALENDARIO", null))
    assertEquals(WidgetMatch.One(offered[4]), matchWidget(offered, "calendário", "mes"))
  }

  @Test
  fun `only placing needs Medra in front`() {
    val none = kotlinx.serialization.json.JsonObject(emptyMap())
    assertFalse(PhoneAction(WidgetKind.List.wire, none, "").needsFront)
    assertTrue(PhoneAction(WidgetKind.Add.wire, none, "").needsFront)
    assertEquals(setOf("home_widgets", "home_add_widget"), WidgetKind.entries.map { it.wire }.toSet())
  }
}
