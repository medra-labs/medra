package dev.medra.app.ui.settings

import dev.medra.app.R
import dev.medra.app.data.ServerSetting
import dev.medra.app.data.ServerSettingsClient
import dev.medra.app.settings.BarButton
import dev.medra.app.settings.BarSettings
import dev.medra.app.widgets.WidgetLaunch
import dev.medra.app.widgets.parseLaunch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** GET /settings as services/src/medra/overrides.py writes it: one row of each kind and each reason. */
private const val LISTING = """
{"settings": [
 {"name": "web_enabled", "description": "Whether agents may search the web.", "kind": "switch", "editable": true, "reason": null, "changed": false, "optional": false, "value": true, "base": true},
 {"name": "max_tool_rounds", "description": "How many times in one turn the model may ask for tools.", "kind": "number", "editable": true, "reason": null, "changed": true, "optional": false, "value": 7, "base": 4, "ge": 0},
 {"name": "provider_timeout_seconds", "description": "How long a call may wait.", "kind": "decimal", "editable": true, "reason": null, "changed": false, "optional": false, "value": 60.0, "base": 60.0, "gt": 0},
 {"name": "language", "description": "The language every text is written in.", "kind": "text", "editable": true, "reason": null, "changed": false, "optional": true, "value": null, "base": null},
 {"name": "web_safesearch", "description": "How strictly.", "kind": "choice", "editable": true, "reason": null, "changed": false, "optional": false, "value": "moderate", "base": "moderate", "choices": ["on", "moderate", "off"]},
 {"name": "auth_token", "description": "An admin token.", "kind": "text", "editable": false, "reason": "secret", "changed": false, "optional": true, "set": true},
 {"name": "auth_required", "description": "Every request needs a device token.", "kind": "switch", "editable": false, "reason": "security", "changed": false, "optional": false, "value": true, "base": true},
 {"name": "public_url", "description": "The address phones reach this server at.", "kind": "text", "editable": false, "reason": "network", "changed": false, "optional": true, "value": null, "base": null},
 {"name": "notes_dir", "description": "", "kind": "path", "editable": false, "reason": "path", "changed": false, "optional": false, "value": "/srv/notes", "base": "/srv/notes"},
 {"name": "models", "description": "", "kind": "map", "editable": false, "reason": "complex", "changed": false, "optional": false, "value": {"default": {"provider": "deepseek"}, "strong": {}}, "base": {}},
 {"name": "proactive_tools", "description": "", "kind": "list", "editable": false, "reason": "complex", "changed": false, "optional": false, "value": ["notes_read", "weather"], "base": []},
 {"name": "delegation", "description": "", "kind": "group", "editable": false, "reason": "complex", "changed": false, "optional": false, "value": null},
 {"name": "delegation.max_depth", "description": "How deep a hand-off may go.", "kind": "number", "editable": true, "reason": null, "changed": false, "optional": false, "value": 2, "base": 2, "ge": 0},
 {"name": "app_maker_job", "description": "", "kind": "text", "editable": false, "reason": "long_text", "changed": false, "optional": false, "value": "a long prompt", "base": "a long prompt"},
 {"name": "core_agent", "description": "The agent that is always there.", "kind": "text", "editable": false, "reason": "server", "changed": false, "optional": false, "value": "general", "base": "general"}
]}
"""

/** The Ajustes screen, the Advanced section's one rule for every kind of setting, and the bar that opens them. */
class SettingsLogicTest {
  private val settings = ServerSettingsClient.listing(LISTING).settings
  private fun named(name: String) = settings.first { it.name == name }

  @Test
  fun one_function_says_how_every_kind_of_setting_is_shown_and_changed() {
    val expected =
      mapOf(
        "web_enabled" to SettingControl.Switch,
        "max_tool_rounds" to SettingControl.Field(FieldKind.Number),
        "provider_timeout_seconds" to SettingControl.Field(FieldKind.Decimal),
        "language" to SettingControl.Field(FieldKind.Text),
        "web_safesearch" to SettingControl.Choice(listOf("on", "moderate", "off")),
        "auth_token" to SettingControl.ReadOnly(R.string.advanced_why_secret),
        "auth_required" to SettingControl.ReadOnly(R.string.advanced_why_security),
        "public_url" to SettingControl.ReadOnly(R.string.advanced_why_network),
        "notes_dir" to SettingControl.ReadOnly(R.string.advanced_why_path),
        "models" to SettingControl.ReadOnly(R.string.advanced_why_complex),
        "proactive_tools" to SettingControl.ReadOnly(R.string.advanced_why_complex),
        "delegation" to SettingControl.ReadOnly(R.string.advanced_why_complex),
        "delegation.max_depth" to SettingControl.Field(FieldKind.Number),
        "app_maker_job" to SettingControl.ReadOnly(R.string.advanced_why_long_text),
        "core_agent" to SettingControl.ReadOnly(R.string.advanced_why_server),
      )
    assertEquals(expected.keys, settings.map { it.name }.toSet())
    // The table holds every kind the server has and every reason it gives.
    assertEquals(setOf("switch", "number", "decimal", "text", "choice", "path", "list", "map", "group"), settings.map { it.kind }.toSet())
    assertEquals(setOf("secret", "security", "network", "path", "complex", "long_text", "server"), settings.mapNotNull { it.reason }.toSet())
    for (setting in settings) assertEquals(setting.name, expected[setting.name], controlOf(setting))
    // A kind the phone does not know is shown and left to the server, even marked editable.
    assertEquals(SettingControl.ReadOnly(R.string.advanced_why_server), controlOf(ServerSetting("x", kind = "colour", editable = true)))
  }

  @Test
  fun what_is_written_becomes_the_value_the_setting_takes_or_nothing() {
    assertEquals(JsonPrimitive(12L), parsedInput(FieldKind.Number, " 12 ", optional = false))
    assertNull(parsedInput(FieldKind.Number, "12.5", optional = false))
    assertNull(parsedInput(FieldKind.Number, "", optional = false))
    assertEquals(JsonPrimitive(2.5), parsedInput(FieldKind.Decimal, "2,5", optional = false))
    assertEquals(JsonNull, parsedInput(FieldKind.Text, "  ", optional = true))
    assertEquals(JsonPrimitive("Español"), parsedInput(FieldKind.Text, "Español", optional = true))
    assertEquals("7", inputOf(named("max_tool_rounds").value))
    assertEquals("", inputOf(named("language").value))
    assertTrue(isOn(named("web_enabled").value))
  }

  @Test
  fun a_value_reads_in_one_line_and_a_secret_never_comes() {
    assertEquals("default, strong", shownValue(named("models").value))
    assertEquals("notes_read, weather", shownValue(named("proactive_tools").value))
    assertNull(shownValue(named("auth_token").value))
    assertEquals(true, named("auth_token").set)
    assertNull(shownValue(JsonNull))
    assertEquals(200, shownValue(JsonPrimitive("x".repeat(500)))!!.length)
    assertEquals("a, b", shownValue(buildJsonArray { add("a"); add("b") }))
    assertEquals("k", shownValue(buildJsonObject { put("k", 1) }))
  }

  @Test
  fun texts_kept_by_language_are_named_by_their_languages_not_their_codes() {
    // Avanzado listed a setting's texts as "en, es"; a person reads "inglés, español".
    val es = java.util.Locale.forLanguageTag("es-ES")
    val byLanguage = buildJsonObject { put("en", "Thinking"); put("es", "Pensando") }
    assertEquals("inglés, español", shownValue(byLanguage, locale = es))
    assertEquals("English, Spanish", shownValue(byLanguage, locale = java.util.Locale.ENGLISH))
    assertEquals("inglés, portugués (Brasil)", shownValue(buildJsonObject { put("en", "x"); put("pt-BR", "y") }, locale = es))
    // Keys that are not all languages, or with no English among them, are shown as they are.
    assertEquals("en, default", shownValue(buildJsonObject { put("en", 1); put("default", 2) }, locale = es))
    assertEquals("id, to", shownValue(buildJsonObject { put("id", 1); put("to", 2) }, locale = es))
    assertNull(languageNames(listOf("en", "zz"), es))
  }

  @Test
  fun the_search_finds_settings_by_name_words_and_description_without_accents() {
    assertEquals("delegation · max depth", settingWords("delegation.max_depth"))
    assertTrue(matchesSetting(named("max_tool_rounds"), "tool rounds"))
    assertTrue(matchesSetting(named("max_tool_rounds"), "max_tool"))
    assertTrue(matchesSetting(named("web_enabled"), "search web"))
    assertFalse(matchesSetting(named("web_enabled"), "keyboard"))
    assertTrue(matchesQuery("configuracion", "Configuración del servidor"))
    assertTrue(matchesQuery("", "anything"))
  }

  @Test
  fun every_place_has_one_row_and_the_groups_are_all_there() {
    assertEquals(SettingsPlace.entries.toSet(), SETTINGS_ENTRIES.map { it.place }.toSet())
    assertEquals(SETTINGS_ENTRIES.size, SETTINGS_ENTRIES.map { it.place }.distinct().size)
    assertEquals(SettingsSection.entries.toSet(), SETTINGS_ENTRIES.map { it.section }.toSet())
  }

  @Test
  fun the_bar_is_open_apps_home_and_back_and_the_drawer_is_a_swipe_away() {
    val bar = BarSettings().buttons
    // A Samsung S21's three buttons, in its order (docs/DECISIONS.md, "The bottom of the home is a dock and three buttons").
    assertEquals(listOf(BarButton.OpenApps, BarButton.Home, BarButton.Back), bar)
    assertEquals(BarButton.Home, bar[bar.size / 2])
    assertFalse(BarButton.AllApps in bar)
    assertEquals(WidgetLaunch.Settings, parseLaunch("medra://settings"))
  }
}
