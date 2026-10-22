package dev.medra.app.settings

/** A language the person can pick, written in its own language ([name]), which is also what the agents are told. */
data class LanguageOption(val name: String)

/** One part of the Personalization screen: its title (a string resource's name) and the preferences it shows, in order. */
data class PersonalizationSection(val id: String, val preferences: List<String>)

/**
 * How the Personalization screen (docs/DECISIONS.md, "Personalization and one settings screen with everything") lays out
 * the person's profile. The preferences themselves, their choices and their limits are the server's (profile_preferences);
 * these are only where the phone puts them and the languages it offers.
 */
data class PersonalizationSettings(
  /** In order. A preference the server has and no section names goes in the last one. */
  val sections: List<PersonalizationSection> =
    listOf(
      PersonalizationSection("style", listOf("style")),
      PersonalizationSection("you", listOf("name", "address", "language", "about")),
      PersonalizationSection("answers", listOf("answers", "length", "visual")),
    ),
  /** The preference shown as the base style: its choices are always open, one tap away. */
  val stylePreference: String = "style",
  /** The preference the language list sets. */
  val languagePreference: String = "language",
  /** The languages offered, each in its own language. A value the person set before that is not here is shown too, chosen. */
  val languages: List<LanguageOption> =
    listOf("Español", "English", "Català", "Galego", "Euskara", "Português", "Français", "Deutsch", "Italiano").map(::LanguageOption),
)
