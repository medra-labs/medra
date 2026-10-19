package dev.medra.app.settings

/** What a person may want to change about the home screen. The defaults are plain values, not code paths. */
data class HomeSettings(
  /** Show the apps on the home screen, or leave them to the system. */
  val showApps: Boolean = true,
  /** How many app icons fit in a row, on a page of the home and in the drawer. */
  val appColumns: Int = 4,
  /** How many rows of icons a page of the home holds. A page holds [appColumns] times this many apps. */
  val pageRows: Int = 5,
  /** How many of the apps live in the dock at the bottom instead of the pages. */
  val dockSize: Int = 4,
  /** The first time, fill the dock and the pages with the installed apps in order. Off leaves the home empty to be built by hand. */
  val fillOnFirstRun: Boolean = true,
  /** Fold the dock away while the person is in a conversation. A handle at the bottom brings it back. */
  val hideDockInConversation: Boolean = true,
  /** The card the assistant prepares for the day. */
  val dayCard: DayCardSettings = DayCardSettings(),
  /** Show the dots that say which page the person is on. */
  val pageDots: Boolean = true,
  /** The size of an app's icon, in dp. */
  val iconSizeDp: Int = 52,
  /** The tallest a row of icons gets, in dp; a short screen makes it shorter, never taller. */
  val rowHeightDp: Int = 104,
  /** Moving an icon: the width of the strip at each edge that turns the page, and how long the icon waits in it. */
  val edgeZoneDp: Int = 36,
  val edgeDwellMillis: Int = 600,
  /** How long the other icons take to make room for the one being moved. */
  val reflowMillis: Int = 220,
  /** Edit mode: how far an icon tilts each way, and how long one tilt takes. Off (0) or with less motion, icons take a tone instead. */
  val wobbleDegrees: Float = 0f,
  val wobbleMillis: Int = 240,
  /** Edit mode: how strong the tone under each icon is (0 to 1 of the ink), so the person sees the home can be changed. */
  val editToneAlpha: Float = 0.07f,
  /** The drawer of all apps, a sheet that comes up from the bottom. */
  val drawer: DrawerSettings = DrawerSettings(),
  /** The system's own navigation bar is replaced by Medra's while Medra is in front. */
  val bar: BarSettings = BarSettings(),
  /** Widgets, on this home and on any other launcher. */
  val widgets: WidgetSettings = WidgetSettings(),
) {
  /** How many apps one page holds. */
  val pageCapacity: Int get() = appColumns.coerceAtLeast(1) * pageRows.coerceAtLeast(1)
}

/**
 * The drawer of all apps: a sheet that follows the finger up from the home and settles open or closed on Medra's curve.
 * Let go past [openFraction] of the way (or flicked faster than [flingDpPerSecond]) it goes where the finger was going.
 */
data class DrawerSettings(
  /** How far the sheet has to be pulled, as a share of its height, to stay where the finger took it. */
  val openFraction: Float = 0.3f,
  /** A flick faster than this, in dp per second, settles the sheet the way it went whatever the distance. */
  val flingDpPerSecond: Int = 700,
  /** How long a whole opening and a whole closing take when nothing is pushing them. */
  val openMillis: Int = 420,
  val closeMillis: Int = 300,
  /** The quickest a settle after a flick may be, so a fast flick still reads as movement. */
  val minSettleMillis: Int = 140,
  /** How far, in dp, a finger has to travel up before the home hands the gesture to the drawer. */
  val pullSlopDp: Int = 12,
  /** How dark the home goes under a fully open drawer (0 to 1). */
  val scrim: Float = 0.32f,
)

/** The buttons Medra's own bottom bar can hold. */
enum class BarButton { Back, Home, AllApps }

/**
 * Medra's bottom bar, which takes the place of the system navigation bar while Medra is in front (the system's comes back
 * for a moment with a swipe from the edge). There is no recents button: an app cannot open the recents screen without an
 * accessibility service.
 */
data class BarSettings(
  val enabled: Boolean = true,
  /** In order, left to right, as Samsung's own bar: back on the right. The All apps button lives in the dock when it is not here. */
  val buttons: List<BarButton> = listOf(BarButton.AllApps, BarButton.Home, BarButton.Back),
  val heightDp: Int = 48,
  /** Hide the bar while the keyboard is up. */
  val hideWithKeyboard: Boolean = true,
)
