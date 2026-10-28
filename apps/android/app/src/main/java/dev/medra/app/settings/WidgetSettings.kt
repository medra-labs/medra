package dev.medra.app.settings

/** How many places of the home's grid a widget takes there: [columns] across and [rows] down. */
data class WidgetSpan(val columns: Int, val rows: Int)

/** How a live widget on Medra's home looks while it is read: its last picture, a soft skeleton in its shape, or the system's snapshot. */
enum class WidgetLoading { KeepLast, Skeleton, Snapshot }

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
  val appSpan: WidgetSpan = WidgetSpan(2, 2),
  /**
   * The sizes, in cells, a widget is offered on Medra's home (its menu lists them), and the ones its base templates and
   * the app maker's checks are made for (the server's app_maker_widget_sizes): 2 by 1, 4 by 1, 2 by 2, 4 by 2 and 4 by 4.
   */
  val homeSizes: List<WidgetSpan> = listOf(WidgetSpan(2, 1), WidgetSpan(4, 1), WidgetSpan(2, 2), WidgetSpan(4, 2), WidgetSpan(4, 4)),
  /** A widget can be resized to any number of cells within the grid (3 by 2, 2 by 3); off, it snaps to the nearest of [homeSizes]. */
  val freeResize: Boolean = true,
  /** How a live widget looks while it is read again after it has shown once: its last picture stays, or a quiet skeleton in its shape. */
  val updating: WidgetLoading = WidgetLoading.KeepLast,
  /** How it looks the first time, before it has ever shown: a soft skeleton in its shape, or the snapshot other launchers get. */
  val firstLoad: WidgetLoading = WidgetLoading.Skeleton,
  /** How long the live widget has drawn before its picture is kept for the next time it loads, and before the placeholder over it goes, so a part's first paint never flashes. */
  val pictureSettleMillis: Int = 1500,
  val revealAfterMillis: Int = 350,
  /**
   * A live widget whose read failed (the server not answering yet, as right after an update) is read again after this
   * long, doubling up to [retryMaxMillis], and shows its stand-in meanwhile instead of nothing.
   */
  val retryMillis: Int = 3000,
  val retryMaxMillis: Int = 60_000,
  /** The width of one place of the home, in dp, to work out how many another app's widget needs from its minimum size. */
  val cellDp: Int = 80,
  /** Offer other apps' widgets in the home's Add menu, besides Medra's own. */
  val offerOtherApps: Boolean = true,
  /** The share of the ring's colour its track takes, so the empty part reads as the same ring, faint. */
  val ringTrackAlpha: Float = 0.16f,
  /** The height of the Ask widget's bar, in dp: the same as the home's own Ask tray. */
  val askBarDp: Int = 52,
  /** The corner of a widget, in dp, where the system does not say its own (before Android 12). */
  val cornerDp: Int = 24,
  /**
   * On Medra's own home, an app's widget is drawn live from its widget program with the engine of the app's page
   * (pictures, type, taps). Off, it is the same snapshot other launchers show. Other launchers always get the snapshot.
   */
  val liveOnHome: Boolean = true,
  /** The room round a live widget's pieces on Medra's home, in dp; half the server's app_maker_measure.widget_padding_dp, which renders it. A widget that is one full part goes edge to edge. */
  val livePaddingDp: Int = 16,
  /**
   * Which widget template an app's template takes (`WidgetTemplates.kt`): water, habit, meditation, mood, workout, tracker,
   * countdown, checklist, weather or plain. A template not listed is plain: its figure and the lines under it.
   */
  val sectors: Map<String, String> = mapOf(
    "hydration" to "water", "counter" to "habit", "meditation" to "meditation", "mood" to "mood", "workout" to "workout",
    "tracker" to "tracker", "countdown" to "countdown", "checklist" to "checklist", "weather" to "weather", "live" to "plain",
  ),
  /** From this width a widget takes its medium (4 by 2) layout, and from this height too its large (4 by 4) one. */
  val wideFromDp: Int = 240,
  val tallFromDp: Int = 240,
  /** The padding is this share of the system's widget corner, between the two limits, so the content sits evenly in the rounded shape. */
  val paddingPerRadius: Float = 0.6f,
  val paddingMinDp: Int = 12,
  val paddingMaxDp: Int = 18,
  /** The room between the parts of a widget, between its columns, and between a picture and its figure. */
  val gapDp: Int = 6,
  val columnGapDp: Int = 16,
  val figureGapDp: Int = 10,
  /** The app's icon in the header, and the room after it. */
  val headerIconDp: Int = 16,
  val headerGapDp: Int = 6,
  /** The smallest a ring or a face beside the figure may be. */
  val visualMinDp: Int = 36,
  /** The circle before an item still to do, and the height of a bar of progress. */
  val itemMarkDp: Int = 14,
  val barDp: Int = 6,
  /** The room inside the widget's button round its label. */
  val buttonPadHorizontalDp: Int = 14,
  val buttonPadVerticalDp: Int = 6,
  /**
   * How much the header and the quiet line at the bottom matter when room is short, on the templates' scale: 0 always
   * shows, a higher number goes sooner. The parts of a template run from 0 (the key figure) to about 4.
   */
  val headerPriority: Int = 2,
  val footerPriority: Int = 2,
  /**
   * How room is made when it is short. Above [keepAllAboveSp] the figure only gets smaller; from there what matters this
   * little (this priority and up) may go too; only once the figure is at [dropAllBelowSp] or less does anything else go,
   * least important first.
   */
  val keepAllAboveSp: Int = 20,
  val shrinkBeforeDropping: Int = 3,
  val dropAllBelowSp: Int = 16,
  /** Pictures are drawn at the screen's density, but never more than this many pixels per dp, so a widget stays light. */
  val pictureMaxScale: Float = 3f,
  /** A ring's stroke as a share of its size. */
  val ringStrokeShare: Float = 0.12f,
  /** The eyes and mouth of a mood's face, over its colour (ARGB). */
  val faceInk: Long = 0xD9101214,
  /** The day labels under a week, in sp: Medra's smallest size. */
  val chartLabelSp: Float = 12f,
  /** The widest a bar of the week may be, in dp. */
  val barMaxDp: Float = 14f,
  /** Today's bar (and a day done), the past days' bars, and the area under a sparkline, as alpha out of 255 over the ink. */
  val chartTodayAlpha: Int = 217,
  val chartPastAlpha: Int = 56,
  val sparkAreaAlpha: Int = 22,
  /** The hairline round the water glass: its width in dp and its alpha over the quiet ink. */
  val glassRimDp: Float = 1.5f,
  val glassRimAlpha: Int = 90,
)
