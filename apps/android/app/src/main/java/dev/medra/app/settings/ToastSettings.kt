package dev.medra.app.settings

enum class ToastPosition { Top, Bottom }

/** What a person may want to change about the messages that arrive and go: where they show, for how long and how many. */
data class ToastSettings(
  val position: ToastPosition = ToastPosition.Top,
  /** How long a toast stays once it is on screen, unless it asks for its own. */
  val durationMillis: Long = 5000,
  /** How many are on screen at once. A new one past it retires the oldest. */
  val max: Int = 3,
)
