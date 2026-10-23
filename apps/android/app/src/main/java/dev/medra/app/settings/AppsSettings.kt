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
    "weather" to listOf("now_text", "condition_text"),
  ),
  /** What goes between the parts of the line, and by template where it differs: a countdown's "12" and "days left" read as one. */
  val summarySeparator: String = " · ",
  val summarySeparators: Map<String, String> = mapOf("countdown" to " "),
  /** How a paused app is dimmed, in its page, its row and its icon on the home. */
  val pausedAlpha: Float = 0.55f,
  /** How many lines an app's name may take in its page's header, beside its actions, before its end fades. */
  val titleLines: Int = 1,
  /** How many first letters a word of an app's name shares with its kind to say it already ("Meditar", "Meditación"). */
  val kindStemLength: Int = 5,
  /** The corner of an app's icon, as a share of its size: 0.5 is round, like the installed apps on the home. */
  val iconCorner: Float = 0.5f,
  /** The share of the icon its glyph takes. */
  val glyphShare: Float = 0.46f,
  /** How much of the app's colour the soft tint of the "tint" icon look takes over the surface, in light and in dark. */
  val iconTintLight: Float = 0.16f,
  val iconTintDark: Float = 0.26f,
  /** The glyph on the app's colour tile of the "tile" icon look. */
  val iconTileGlyph: Long = 0xFFFFFFFF,
  /** How long the small line under the screen says what happened ("Logged", "Paused") before it goes. */
  val noticeMillis: Long = 2400,
  /** How long a call waits to connect, and to read a note app's answer, in milliseconds. */
  val connectTimeoutMillis: Int = 10_000,
  val readTimeoutMillis: Int = 15_000,
  /**
   * How long reading an app may take: a live screen that is due is made by the model before the backend answers (about
   * 10 s, up to the backend's own `app_live_timeout_seconds`, 120 by default).
   */
  val liveReadTimeoutMillis: Int = 150_000,
  /** How much a live screen is dimmed while its next one is made. */
  val makingAlpha: Float = 0.5f,
  /** How long the screen takes to dim, or to come back, in milliseconds. */
  val dimMillis: Int = 360,
  /** How long the page waits for a first screen before saying it is being made, so a quick read shows nothing. */
  val makingHintDelayMillis: Int = 900,
  /** Keep the last screen of each live app on the phone, so opening it shows that screen while the next is made. */
  val keepLastLiveScreen: Boolean = true,
  /** The wait a refresh says when the backend refuses it as too soon and does not say how long. */
  val refreshWaitSeconds: Int = 30,
  /** How much of the screen Medra opened from inside an app may take at most, so the app stays in sight above it. */
  val medraSheetShare: Float = 0.62f,
  /**
   * An app opens in its own task by growing out of the icon or row it was tapped on, as an app does from a launcher's icon.
   * Off, it takes the system's own app-open transition. With less motion it appears at once either way.
   */
  val openGrowsFromIcon: Boolean = true,
)
