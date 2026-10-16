package dev.medra.app.settings

/** What a person may want to change about the home screen. The defaults are plain values, not code paths. */
data class HomeSettings(
  /** Show the apps on the home screen, or leave them to the system. */
  val showApps: Boolean = true,
  /** How many app icons fit in a row. */
  val appColumns: Int = 4,
)
