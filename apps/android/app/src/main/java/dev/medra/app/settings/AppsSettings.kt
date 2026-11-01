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
  /**
   * Every app's page is full screen (decided 2026-10-31): no header bar, its screen drawn edge to edge under the status bar
   * and under the home line, which sits over it with no strip, and the agent's face floating in a corner ([appPageFrame]).
   * Off, the page has its header and the home line its own strip, under the screen.
   */
  val fullBleed: Boolean = true,
  /** The top corner the agent's face floats in: the end (right in a left-to-right language) or the start. */
  val floatingAtStart: Boolean = false,
  /** How far below the status bar, and in from the side, the floating face sits, in dp. */
  val floatingTopDp: Int = 4,
  val floatingSideDp: Int = 8,
  /** Over a page of pieces, what scrolls up fades out under the status bar and the face in the page's own tone, this strong at the top edge. */
  val topFadeAlpha: Float = 0.92f,
  /** The line at the bottom of every app, as on an iPhone, and what a swipe up from it does. */
  val homeLine: HomeLineSettings = HomeLineSettings(),
  /**
   * How the page reads whether its screen is light or dark under the status bar and just above the home line, so their
   * icons and the line stay readable: how often, in milliseconds, and the relative luminance (0 to 1) above which a strip
   * counts as light. 0.18 is where dark icons start to contrast more than white ones; a little above it keeps white on a
   * mid blue sky, as people expect.
   */
  val toneSampleMillis: Long = 1200,
  val toneLightAbove: Float = 0.3f,
)

/**
 * The home line inside an app (docs/DECISIONS.md, "Inside an app, Medra's chrome is the iPhone's"), sized and behaving as
 * the iPhone's home indicator: a short rounded line centred at the bottom, dark over a light screen and light over a dark
 * one. A swipe up from it goes to Medra's home; a swipe up that stops and holds, or goes on far up, opens all the apps.
 */
data class HomeLineSettings(
  /** Off, the phone's own navigation shows inside apps instead. */
  val enabled: Boolean = true,
  /**
   * With the phone on gesture navigation the system keeps the strip at the bottom edge for its own home gesture. Above keeps
   * the line, resting over that strip with the swipe that is Medra's; Off leaves home to the system's own gesture.
   */
  val withGestureNavigation: HomeLineWithGestures = HomeLineWithGestures.Above,
  /** The line's size and how far above the bottom edge it sits, in dp (the iPhone's is 134 by 5, 8 above the edge). */
  val widthDp: Int = 134,
  val heightDp: Float = 5f,
  val bottomDp: Int = 8,
  /** How much of the line's ink shows over the screen (0 to 1). */
  val inkAlpha: Float = 0.9f,
  /** The room kept at the bottom of a screen for the line, in dp, so nothing to read or tap rests under it. */
  val reserveDp: Int = 24,
  /** How tall the strip over the bottom edge is where a swipe up starts the gesture, in dp; a tap there still reaches the app. */
  val touchDp: Int = 40,
  /** How far, in dp, the finger goes up before the gesture is the line's and no longer the app's. */
  val slopDp: Int = 8,
  /** Let go after going up this far, in dp, it goes home. */
  val homeSwipeDp: Int = 40,
  /** A flick up faster than this, in dp per second, goes home however far it went (even with all the apps engaged). */
  val flingDpPerSecond: Int = 700,
  /** Stopped this long, in milliseconds, at least [holdMinDp] up, the swipe opens all the apps when it is let go. */
  val holdMillis: Int = 280,
  /** How far, in dp, the finger may drift and still count as stopped. */
  val holdStillDp: Int = 10,
  val holdMinDp: Int = 56,
  /** Taken this far up, in dp, the swipe opens all the apps when it is let go, without stopping. */
  val drawerDragDp: Int = 240,
  /** How far, in dp, the line rises with the finger, so the person sees it is being moved. */
  val followDp: Int = 24,
  /** How long, in milliseconds, the line takes to settle back when let go. */
  val settleMillis: Int = 300,
)

/** What the home line does when the phone is navigated by gestures. */
enum class HomeLineWithGestures { Above, Off }
