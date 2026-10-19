package dev.medra.app.settings

/**
 * What a person may want to change about the day card the assistant prepares each morning. Defaults are plain values.
 * Where it sits on the home is the home's layout now (a block on the grid, `HomeSettings.firstPage`), not a setting here.
 */
data class DayCardSettings(
  /** Show the card at all. Off, the app never asks the backend for it. */
  val enabled: Boolean = true,
  /** How long a card that was fetched counts as current before the home asks the backend again. The backend keeps one card per day, so asking is cheap. Zero asks once per day. */
  val askAgainAfterMinutes: Int = 180,
  /** How long to wait before trying again after the backend could not be reached or had no card. */
  val retryAfterMinutes: Int = 5,
  /** The most room the card takes on the home; a longer card scrolls inside it, so the Ask tray and the apps stay in view. */
  val maxHeightDp: Int = 320,
  /** How tall the fade at the bottom of a card longer than its block is. */
  val overflowFadeDp: Int = 28,
  /** The status line waits this long before it shows, so a quick answer shows nothing at all. */
  val statusDelayMillis: Int = 400,
  /** How long to wait for the backend, which prepares the card the first time it is asked for (a model call). */
  val loadTimeoutSeconds: Int = 100,
  /** Show the small actions under the card: prepare a new one, and ask about it. */
  val showActions: Boolean = true,
)
