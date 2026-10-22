package dev.medra.app.settings

/**
 * How a searchable picker behaves (ui/components/SearchPicker.kt): how tall its list may grow before it scrolls, and how
 * long it waits after a key before it asks a server for what matches.
 */
data class PickerSettings(
  val listMaxHeightDp: Int = 280,
  val searchDelayMillis: Long = 250,
  /** How long an opening picker waits for its options to unfold before it scrolls them into view. */
  val revealDelayMillis: Long = 600,
  /** Up to how many agents a chooser shows them as chips in a row; more, and it is the searchable picker. */
  val chipsUpTo: Int = 6,
  /** From how many things on offer the home's Add sheet has a search field over them. */
  val addSearchFrom: Int = 8,
)
