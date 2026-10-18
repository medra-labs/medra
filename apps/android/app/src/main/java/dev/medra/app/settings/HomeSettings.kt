package dev.medra.app.settings

/** What a person may want to change about the home screen. The defaults are plain values, not code paths. */
data class HomeSettings(
  /** Show the apps on the home screen, or leave them to the system. */
  val showApps: Boolean = true,
  /** How many app icons fit in a row. */
  val appColumns: Int = 4,
  /** How many of the apps live in the dock at the bottom instead of the grid. */
  val dockSize: Int = 4,
  /** Fold the dock away while the person is in a conversation. A handle at the bottom brings it back. */
  val hideDockInConversation: Boolean = true,
  /** The card the assistant prepares for the day. */
  val dayCard: DayCardSettings = DayCardSettings(),
)
