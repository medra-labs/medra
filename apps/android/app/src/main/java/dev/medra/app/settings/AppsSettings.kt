package dev.medra.app.settings

/** What a person may want to change about the apps agents make. The defaults are plain values, not code paths. */
data class AppsSettings(
  /**
   * The figures of an app's data (`data.summary`) that make its one line in a list, by template, joined.
   * The first template-free key that exists, `line`, wins when the backend sends one.
   */
  val summaryKeys: Map<String, List<String>> = mapOf(
    "tracker" to listOf("ring_sub"),
    "counter" to listOf("today_text", "streak_text"),
    "countdown" to listOf("days_text", "state_text"),
    "checklist" to listOf("left_text"),
  ),
  /** What goes between the parts of the line, and by template where it differs: a countdown's "12" and "days left" read as one. */
  val summarySeparator: String = " · ",
  val summarySeparators: Map<String, String> = mapOf("countdown" to " "),
  /** How a paused app is dimmed, in its page, its row and its icon on the home. */
  val pausedAlpha: Float = 0.55f,
  /** The corner of an app's icon, as a share of its size: 0.5 is round, like the installed apps on the home. */
  val iconCorner: Float = 0.5f,
  /** The share of the icon its glyph takes. */
  val glyphShare: Float = 0.46f,
  /** How long the small line under the screen says what happened ("Logged", "Paused") before it goes. */
  val noticeMillis: Long = 2400,
)
