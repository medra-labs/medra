package dev.medra.app.ui.settings

import androidx.annotation.StringRes
import dev.medra.app.R
import dev.medra.app.data.ServerSetting
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** The places the Ajustes screen opens, one per row. */
enum class SettingsPlace { Personalization, Models, Connections, HomeAssistant, Notifications, Offers, Learning, Appearance, Agents, Skills, Autonomy, Server, Features, Advanced, WhatsNew, Welcome, Privacy, Credits, Scenarios, PhoneControl, Wallpaper }

/**
 * The groups of the Ajustes screen, in order, each with its heading: the home (first, since the zoomed-out home's Ajustes
 * opens here), the person, their agents, what Medra connects to, what is rare or technical, and about the app.
 */
enum class SettingsSection(@StringRes val heading: Int) {
  Home(R.string.settings_group_home),
  You(R.string.settings_group_you),
  Agents(R.string.settings_group_agents),
  Connections(R.string.settings_group_connections),
  Advanced(R.string.settings_advanced_title),
  About(R.string.settings_about),
}

/**
 * One row of the Ajustes screen: where it goes, its icon and its name. The row shows only those; [summary] and [keywords]
 * are words it is found by in the search, never shown under it.
 */
data class SettingsEntry(
  val place: SettingsPlace,
  val icon: String,
  @StringRes val title: Int,
  @StringRes val summary: Int,
  @StringRes val keywords: Int,
  val section: SettingsSection,
)

/** Every row of the Ajustes screen (docs/DECISIONS.md, "Personalization and one settings screen with everything"). */
val SETTINGS_ENTRIES: List<SettingsEntry> =
  listOf(
    // The home's switches (dock, Medra page) head the Home group; they are drawn by the screen, not rows that open a place.
    SettingsEntry(SettingsPlace.Appearance, "palette", R.string.settings_icons, R.string.settings_icons_summary, R.string.settings_icons_words, SettingsSection.Home),
    SettingsEntry(SettingsPlace.Wallpaper, "image", R.string.settings_wallpaper, R.string.settings_wallpaper_summary, R.string.settings_wallpaper_words, SettingsSection.Home),
    SettingsEntry(SettingsPlace.Personalization, "user", R.string.profile_title, R.string.settings_personalization_summary, R.string.settings_personalization_words, SettingsSection.You),
    SettingsEntry(SettingsPlace.Learning, "sprout", R.string.learning_title, R.string.settings_learning_summary, R.string.settings_learning_words, SettingsSection.You),
    SettingsEntry(SettingsPlace.Notifications, "bell", R.string.sources_title, R.string.settings_notifications_summary, R.string.settings_notifications_words, SettingsSection.You),
    SettingsEntry(SettingsPlace.Agents, "users", R.string.agents_and_apps, R.string.settings_agents_summary, R.string.settings_agents_words, SettingsSection.Agents),
    SettingsEntry(SettingsPlace.Skills, "book-open", R.string.skills_title, R.string.settings_skills_summary, R.string.settings_skills_words, SettingsSection.Agents),
    SettingsEntry(SettingsPlace.Offers, "circle-plus", R.string.offers_title, R.string.settings_offers_summary, R.string.settings_offers_words, SettingsSection.Agents),
    SettingsEntry(SettingsPlace.Autonomy, "shield-half", R.string.settings_autonomy, R.string.settings_autonomy_words, R.string.settings_autonomy_words, SettingsSection.Agents),
    SettingsEntry(SettingsPlace.PhoneControl, "hand", R.string.phone_control_title, R.string.phone_control_summary, R.string.phone_control_words, SettingsSection.Agents),
    SettingsEntry(SettingsPlace.Connections, "plug", R.string.connections, R.string.settings_connections_summary, R.string.settings_connections_words, SettingsSection.Connections),
    SettingsEntry(SettingsPlace.HomeAssistant, "house", R.string.home_assistant_title, R.string.settings_home_assistant_summary, R.string.settings_home_assistant_words, SettingsSection.Connections),
    SettingsEntry(SettingsPlace.Server, "server", R.string.pair_link, R.string.settings_server_summary, R.string.settings_server_words, SettingsSection.Connections),
    SettingsEntry(SettingsPlace.Models, "cpu", R.string.models_title, R.string.settings_models_summary, R.string.settings_models_words, SettingsSection.Advanced),
    SettingsEntry(SettingsPlace.Features, "toggle-right", R.string.settings_features_title, R.string.settings_features_summary, R.string.settings_features_words, SettingsSection.Advanced),
    SettingsEntry(SettingsPlace.Advanced, "sliders-horizontal", R.string.settings_advanced_row, R.string.settings_advanced_summary, R.string.settings_advanced_words, SettingsSection.Advanced),
    SettingsEntry(SettingsPlace.WhatsNew, "sparkles", R.string.settings_whats_new, R.string.settings_whats_new_summary, R.string.settings_whats_new_words, SettingsSection.About),
    SettingsEntry(SettingsPlace.Welcome, "door-open", R.string.settings_welcome, R.string.settings_welcome_summary, R.string.settings_welcome_words, SettingsSection.About),
    SettingsEntry(SettingsPlace.Privacy, "shield-check", R.string.settings_privacy, R.string.settings_privacy_summary, R.string.settings_privacy_words, SettingsSection.About),
    SettingsEntry(SettingsPlace.Credits, "book-heart", R.string.settings_credits, R.string.settings_credits_summary, R.string.settings_credits_words, SettingsSection.About),
    SettingsEntry(SettingsPlace.Scenarios, "play", R.string.settings_scenarios_title, R.string.settings_scenarios_summary, R.string.settings_scenarios_words, SettingsSection.About),
  )

/** Lower case and without accents, so "configuracion" finds "Configuración". */
fun folded(text: String): String =
  java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

/** Every word of [query] is somewhere in [texts]. An empty query matches everything. */
fun matchesQuery(query: String, vararg texts: String): Boolean {
  val words = folded(query).split(' ').filter { it.isNotBlank() }
  if (words.isEmpty()) return true
  val haystack = folded(texts.joinToString(" "))
  return words.all { it in haystack }
}

/** A server setting's name as words: `delegation.max_depth` reads "delegation · max depth". */
fun settingWords(name: String): String = name.split('.').joinToString(" · ") { it.replace('_', ' ') }

/** A server setting is found by its name (as words or as written) and what it is for. */
fun matchesSetting(setting: ServerSetting, query: String): Boolean = matchesQuery(query, setting.name, setting.title, settingWords(setting.name), setting.description)

/** How a server setting is named on screen: its title in the person's language, or its name in words when the server has none. */
fun ServerSetting.shown(): String = title.ifBlank { settingWords(name) }

/** How a server setting is shown and changed on the phone. One function decides it for every kind, tested over all of them. */
sealed interface SettingControl {
  data object Switch : SettingControl

  data class Choice(val choices: List<String>) : SettingControl

  /** A tray to write in: a whole number, a decimal or a short text. */
  data class Field(val kind: FieldKind) : SettingControl

  /** Shown, not changed here, with the reason in the person's words. */
  data class ReadOnly(@StringRes val reason: Int) : SettingControl
}

enum class FieldKind { Number, Decimal, Text }

fun controlOf(setting: ServerSetting): SettingControl {
  if (!setting.editable) return SettingControl.ReadOnly(reasonOf(setting.reason))
  return when (setting.kind) {
    "switch" -> SettingControl.Switch
    "choice" -> SettingControl.Choice(setting.choices)
    "number" -> SettingControl.Field(FieldKind.Number)
    "decimal" -> SettingControl.Field(FieldKind.Decimal)
    "text" -> SettingControl.Field(FieldKind.Text)
    // A kind the phone does not know how to change yet is shown and left to the server.
    else -> SettingControl.ReadOnly(R.string.advanced_why_server)
  }
}

/** Why a setting stays on the server, in the person's words. */
@StringRes
fun reasonOf(reason: String?): Int =
  when (reason) {
    "secret" -> R.string.advanced_why_secret
    "security" -> R.string.advanced_why_security
    "network" -> R.string.advanced_why_network
    "path" -> R.string.advanced_why_path
    "complex" -> R.string.advanced_why_complex
    "long_text" -> R.string.advanced_why_long_text
    else -> R.string.advanced_why_server
  }

/** What the person wrote, as the value the setting takes, or null when it is not one. Empty is "no value" for one that may have none. */
fun parsedInput(kind: FieldKind, text: String, optional: Boolean): JsonElement? {
  val t = text.trim()
  if (t.isEmpty()) return if (optional) JsonNull else if (kind == FieldKind.Text) JsonPrimitive("") else null
  return when (kind) {
    FieldKind.Number -> t.toLongOrNull()?.let { JsonPrimitive(it) }
    FieldKind.Decimal -> t.replace(',', '.').toDoubleOrNull()?.let { JsonPrimitive(it) }
    FieldKind.Text -> JsonPrimitive(t)
  }
}

/** A value as text in a tray: a primitive as it is, none as empty. */
fun inputOf(value: JsonElement?): String = (value as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content.orEmpty()

/** A switch's state. */
fun isOn(value: JsonElement?): Boolean = (value as? JsonPrimitive)?.booleanOrNull == true

/**
 * A value in a line: a primitive as it is, a list by its items and a map by its keys, at most [max] characters (the row
 * fades what does not fit). A map kept by language (`{"en": ..., "es": ...}`, the texts of a setting) is named by its
 * languages in the person's words ("inglés, español"), not by their codes. Null is none.
 */
fun shownValue(value: JsonElement?, max: Int = 200, locale: java.util.Locale = java.util.Locale.getDefault()): String? {
  val text =
    when (value) {
      null, JsonNull -> return null
      is JsonPrimitive -> value.content
      is JsonArray -> value.joinToString(", ") { shownValue(it, max, locale) ?: "—" }
      // Texts by language always have English, the server's fallback: that tells them from a map whose keys only look like codes.
      is JsonObject -> value.keys.takeIf { "en" in it }?.let { languageNames(it, locale) } ?: value.keys.joinToString(", ")
    }
  return text.take(max)
}

private val LANGUAGE_CODE = Regex("^[a-z]{2,3}([-_][A-Za-z0-9]{2,8})?$")

/**
 * [codes] as the names of their languages in [locale] ("es" is "español" on a phone in Spanish), or null when one of them
 * is not a language code the phone knows: then they are not languages, and are shown as they are.
 */
fun languageNames(codes: Collection<String>, locale: java.util.Locale): String? {
  if (codes.isEmpty()) return null
  val known = java.util.Locale.getISOLanguages().toSet()
  val names = codes.map { code ->
    if (!LANGUAGE_CODE.matches(code)) return null
    val language = java.util.Locale.forLanguageTag(code.replace('_', '-'))
    if (language.language !in known) return null
    language.getDisplayName(locale).takeIf { it.isNotBlank() && it != code } ?: return null
  }
  return names.joinToString(", ")
}
