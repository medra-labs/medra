package dev.medra.app.settings

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * How long a list that grows with use is before the rest waits behind "Ver todo" (your agents, your apps, your routines,
 * the offers, what agents did while you were away), and from how many items its full list offers a search.
 */
data class ListSettings(
  /** How many items a list shows in place. */
  val shown: Int = 5,
  /** From how many items the full list has a search at its top. */
  val searchFrom: Int = 6,
)

val LocalListSettings = staticCompositionLocalOf { ListSettings() }

/**
 * Which standard control a choice gets (docs/DESIGN.md, "Settings and standard controls"): a segmented button for a few
 * short options, a list that opens in its row for a handful or longer ones, and a picker with search for many.
 */
data class ControlSettings(
  /** The most options a segmented button holds. */
  val segmentedMax: Int = 4,
  /** The longest label, in characters, a segment holds without cutting it. */
  val segmentedLabelChars: Int = 12,
  /** The most options a list in its row holds before it becomes a picker with search. */
  val listMax: Int = 7,
)

val LocalControlSettings = staticCompositionLocalOf { ControlSettings() }
