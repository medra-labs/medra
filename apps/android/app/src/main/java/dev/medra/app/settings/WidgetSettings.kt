package dev.medra.app.settings

/** How many places of the home's grid a widget takes there: [columns] across and [rows] down. */
data class WidgetSpan(val columns: Int, val rows: Int)

/** What a person may want to change about Medra's home screen widgets. The defaults are plain values, not code paths. */
data class WidgetSettings(
  /** How often the day card and the apps' widgets are read again in the background. WorkManager runs nothing more often than every 15 minutes. */
  val refreshMinutes: Int = 30,
  /** Refresh only on a network that is up; with none, the widgets keep the last snapshot. */
  val refreshNeedsNetwork: Boolean = true,
  /**
   * When the quiet "Updated at" line shows under a widget: once the last try to read it failed, or once its snapshot is
   * older than this many refresh intervals (the phone slept through some).
   */
  val staleAfterIntervals: Int = 2,
  /** The places a Medra widget takes on Medra's own home. */
  val askSpan: WidgetSpan = WidgetSpan(4, 1),
  val daySpan: WidgetSpan = WidgetSpan(4, 1),
  val appSpan: WidgetSpan = WidgetSpan(2, 2),
  /** The width of one place of the home, in dp, to work out how many another app's widget needs from its minimum size. */
  val cellDp: Int = 80,
  /** Offer other apps' widgets in the home's Add menu, besides Medra's own. */
  val offerOtherApps: Boolean = true,
  /** The ring of an app's widget: its size and the width of its stroke, in dp. */
  val ringDp: Int = 72,
  val ringStrokeDp: Int = 7,
  /** The share of the ring's colour its track takes, so the empty part reads as the same ring, faint. */
  val ringTrackAlpha: Float = 0.16f,
  /** The height of the Ask widget's bar, in dp: the same as the home's own Ask tray. */
  val askBarDp: Int = 52,
  /** The smallest ring a crowded widget (a ring, a streak and a button) shrinks to, in dp. */
  val ringMinDp: Int = 40,
  /** The corner of a widget, in dp; Android 12 and later round it to the launcher's own radius anyway. */
  val cornerDp: Int = 24,
)
