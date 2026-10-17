package dev.medra.app.settings

/**
 * How things move, from docs/DESIGN.md: opening takes about half a second and closing about a third of one, on one
 * curve with no bounce. Every duration is a setting so the look can be changed without touching the screens.
 */
data class MotionSettings(
  val openMillis: Int = 500,
  val closeMillis: Int = 300,
  val pressMillis: Int = 150,
  /** The soft wipe that brings a piece in or takes it out, top to bottom. */
  val wipeMillis: Int = 450,
  /** The gap between one piece of a screen coming into focus and the next. */
  val staggerMillis: Int = 90,
  /** How long the agent's text takes per word as it arrives. */
  val wordMillis: Int = 28,
  /** One turn of the shimmer on a status line. */
  val shimmerMillis: Int = 1400,
  /** Off when the person asks for less motion: travel and wipes become instant changes. */
  val reduced: Boolean = false,
) {
  /** The same settings with every duration at zero, for people who ask for less motion. */
  fun reducedIf(reduce: Boolean): MotionSettings =
    if (!reduce) this else copy(openMillis = 0, closeMillis = 0, pressMillis = 0, wipeMillis = 0, staggerMillis = 0, wordMillis = 0, reduced = true)
}
