package dev.medra.app.settings

/** Light or dark: as the phone is, or always one of them. */
enum class ThemeMode {
  System,
  Light,
  Dark;

  /** Whether the dark look shows, given whether the phone is in dark mode now. */
  fun isDark(systemDark: Boolean): Boolean = when (this) {
    System -> systemDark
    Light -> false
    Dark -> true
  }
}

/** The look before the person picks one in Customize. Their choice is kept on the phone (`ThemeStore`) and wins. */
data class ThemeSettings(
  val mode: ThemeMode = ThemeMode.System,
)
