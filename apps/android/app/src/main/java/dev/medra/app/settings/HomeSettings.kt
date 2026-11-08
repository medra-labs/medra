package dev.medra.app.settings

import dev.medra.app.ui.home.BlockKind
import dev.medra.app.ui.home.HomeItem
import dev.medra.app.ui.home.HomeLook

/** What a person may want to change about the home screen. The defaults are plain values, not code paths. */
data class HomeSettings(
  /** Show the apps on the home screen, or leave them to the system. */
  val showApps: Boolean = true,
  /** How many cells a row of the home's grid has (and how many icons a row of the drawer). */
  val appColumns: Int = 4,
  /** How many rows of cells a page of the home has. The rows share the page's height evenly, up to [rowHeightDp] each. */
  val pageRows: Int = 6,
  /** How many of the apps live in the dock at the bottom instead of the pages. */
  val dockSize: Int = 4,
  /**
   * Apps the first dock leaves out and puts on the pages instead (docs/DECISIONS.md, "One 'Ajustes' and one back"): Android's
   * Settings, whose gear read as Medra's Ajustes in the bar. The person can still put it in the dock, and a dock that has it keeps it.
   */
  val dockLeavesOut: Set<String> = setOf("com.android.settings"),
  /** The first time, fill the dock and the pages with the installed apps in order. Off leaves the home empty to be built by hand. */
  val fillOnFirstRun: Boolean = true,
  /**
   * An app an agent makes goes on the home by itself, at the first free place of the last page (or a new page), as a new
   * install does on a phone's launcher. One the person took off the home never comes back by itself. Off, it waits in Add
   * and in the drawer.
   */
  val placeNewMedraApps: Boolean = true,
  /** Fold the dock away while the person is in a conversation. A handle at the bottom brings it back. */
  val hideDockInConversation: Boolean = true,
  /** Show the dots that say which page the person is on. */
  val pageDots: Boolean = true,
  /** The size of an app's icon, in dp. */
  val iconSizeDp: Int = 52,
  /** The size of an icon with Customize's "Large icons" on, in dp. The names go then, as on iOS. */
  val largeIconSizeDp: Int = 64,
  /** The tallest a row of cells gets, in dp; a short screen makes it shorter, never taller. */
  val rowHeightDp: Int = 128,
  /**
   * What the first page holds the first time (and after the first version's layout is brought over), cell by cell. The Ask
   * bar is not among them: Medra's field opens by holding Home (docs/DECISIONS.md, "The bottom of the home is a dock and
   * three buttons"), and its widget stays in the widget picker for whoever wants it. The greeting, Tu día, the agents and the
   * recent conversations become the server's widgets for them in these same cells (movedToWidgets); Tu día takes two rows,
   * where its figure and its line both fit.
   */
  val firstPage: List<BlockPlacement> = listOf(
    BlockPlacement(BlockKind.Greeting, 0, 0, 4, 1),
    BlockPlacement(BlockKind.DayCard, 1, 0, 4, 2),
    BlockPlacement(BlockKind.Agents, 3, 0, 4, 1),
    BlockPlacement(BlockKind.Away, 4, 0, 4, 1),
    BlockPlacement(BlockKind.Recent, 5, 0, 4, 1),
  ),
  /**
   * The size a block takes when it is added from the Add sheet. The day card takes one row: a day's card is usually a few
   * lines, and a longer one scrolls in its block until the person makes it taller.
   */
  val blockSize: Map<BlockKind, WidgetSpan> = mapOf(
    BlockKind.Greeting to WidgetSpan(4, 1),
    BlockKind.Ask to WidgetSpan(4, 1),
    BlockKind.DayCard to WidgetSpan(4, 1),
    BlockKind.Agents to WidgetSpan(4, 1),
    BlockKind.Recent to WidgetSpan(4, 1),
    BlockKind.MedraApps to WidgetSpan(4, 1),
    BlockKind.Away to WidgetSpan(4, 1),
  ),
  /** How small and how big each kind of block may be made with the handles. */
  val blockRange: Map<BlockKind, ItemSize> = mapOf(
    BlockKind.Greeting to ItemSize(2, 1, 4, 2),
    BlockKind.Ask to ItemSize(2, 1, 4, 1),
    BlockKind.DayCard to ItemSize(2, 1, 4, 4),
    BlockKind.Agents to ItemSize(2, 1, 4, 2),
    BlockKind.Recent to ItemSize(2, 1, 4, 3),
    BlockKind.MedraApps to ItemSize(1, 1, 4, 4),
    BlockKind.Away to ItemSize(2, 1, 4, 3),
  ),
  /** How small and how big a widget or a stack may be made: from one cell (small) up to the whole page. */
  val widgetRange: ItemSize = ItemSize(1, 1, 4, 6),
  /** How many recent conversations the Recent block lists. */
  val recentCount: Int = 3,
  /** How many words of a conversation's first message the Recent block shows. */
  val recentWords: Int = 6,
  /** How many entries the "while you were away" block holds at most; it shows as many as fit. */
  val awayCount: Int = 6,
  /** Whether what the block showed counts as seen once the person leaves the home, so it clears (it stays in the wake log). */
  val awayClearOnLeave: Boolean = true,
  /** How often the blocks (agents, recent conversations, while you were away) are read again while the home is in front, in seconds. */
  val feedRefreshSeconds: Int = 60,
  /** How the home looks the first time: icon style, tint, labels, wallpaper. Customize changes it, and the layout keeps it. */
  val look: HomeLook = HomeLook(),
  /** The wallpapers Medra draws with a shader, how often a moving one is drawn and at what resolution. */
  val wallpapers: WallpaperSettings = WallpaperSettings(),
  /** The tints Customize offers for the tinted icon style, as ARGB. The first, null, is the neutral one. Violet is left out: it stays for agents. */
  val tints: List<Long?> = listOf(null, 0xFF5B7A99, 0xFF4F8A7B, 0xFFB0703F, 0xFFA65A6A, 0xFF6F7F52),
  /** How long a drag holds over another icon before dropping on it makes a folder (or over a widget, a stack). */
  val mergeHoverMillis: Int = 350,
  /** The room over the grid, in dp, so the first row is not under the status bar line. */
  val topRoomDp: Int = 8,
  /**
   * The zoomed-out pages that holding the background opens, as on One UI: how small a page gets (1 is its own size), where
   * it shrinks toward (0 its top, 1 its bottom, so the buttons have room under it), and the room between two pages.
   */
  val overviewScale: Float = 0.68f,
  val overviewPivotY: Float = 0.28f,
  val overviewGapDp: Int = 14,
  /** A page held in the zoomed-out view moves one place once it is dragged this share of a page's width. */
  val pageMoveShare: Float = 0.5f,
  /** How many of an app's own shortcuts its popup shows at most, and their icons' size in pixels. */
  val popupShortcuts: Int = 4,
  val shortcutIconPx: Int = 96,
  /** How opaque the glass under Medra's blocks, the page dots, the dock and Medra's bar is while a photo is the wallpaper (0 to 1), so their words stay readable. */
  val glassAlpha: Float = 0.72f,
  /** How strong the hairline round that glass is (0 to 1 of the ink). */
  val glassHairlineAlpha: Float = 0.08f,
  /** The touch target of a resize handle, in dp. */
  val handleDp: Int = 40,
  /** Moving an icon: the width of the strip at each edge that turns the page, and how long the icon waits in it. */
  val edgeZoneDp: Int = 36,
  val edgeDwellMillis: Int = 600,
  /** How long the other icons take to make room for the one being moved. */
  val reflowMillis: Int = 220,
  /** The drawer of all apps, a sheet that comes up from the bottom. */
  val drawer: DrawerSettings = DrawerSettings(),
  /** The system's own navigation bar is replaced by Medra's while Medra is in front. */
  val bar: BarSettings = BarSettings(),
  /** Open apps, from the bar's first button. */
  val openApps: OpenAppsSettings = OpenAppsSettings(),
  /** Widgets, on this home and on any other launcher. */
  val widgets: WidgetSettings = WidgetSettings(),
  /** The Medra page left of the first page. */
  val medraPage: MedraPageSettings = MedraPageSettings(),
  /** What the review of the home (ui/home/HomeReview.kt) warns about. It only advises. */
  val review: HomeReviewSettings = HomeReviewSettings(),
  /** The pictures an agent fetches for the home: how big they may be and how long the phone waits. */
  val agentImage: AgentImageSettings = AgentImageSettings(),
) {
  /** How many cells one page has. */
  val pageCapacity: Int get() = appColumns.coerceAtLeast(1) * pageRows.coerceAtLeast(1)

  /** The sizes [item] may take, for the resize handles. Icons and folders keep one cell. */
  fun sizes(item: HomeItem): ItemSize = when (item) {
    is HomeItem.Block -> blockRange[item.kind] ?: ItemSize()
    is HomeItem.Widget, is HomeItem.Stack, is HomeItem.Piece, is HomeItem.Generic, is HomeItem.Group -> widgetRange
    else -> ItemSize(1, 1, 1, 1)
  }

  /** The size [item] takes when the person asks for [w] by [h]: a widget or a stack goes through [widgetSpanFor]. */
  fun fitSize(item: HomeItem, w: Int, h: Int): Pair<Int, Int> = when (item) {
    is HomeItem.Widget, is HomeItem.Stack, is HomeItem.Piece, is HomeItem.Generic, is HomeItem.Group -> widgetSpanFor(w, h, widgets, appColumns).let { it.columns to it.rows }
    else -> w to h
  }
}

/**
 * The one rule for a widget's size on Medra's home, whichever way it is resized (the handle, TalkBack, its menu): with
 * free resize any number of cells is kept as asked; without it, the nearest of the offered sizes ([WidgetSettings.homeSizes])
 * that fits [columns] across, by how many cells it is off, the bigger one when two are as near.
 */
fun widgetSpanFor(w: Int, h: Int, settings: WidgetSettings, columns: Int): WidgetSpan {
  if (settings.freeResize) return WidgetSpan(w, h)
  val offered = widgetSizeChoices(settings, columns)
  // Halfway between two, the bigger one: the handle was taken that far.
  return offered.minWithOrNull(compareBy<WidgetSpan>({ kotlin.math.abs(it.columns - w) + kotlin.math.abs(it.rows - h) }, { -(it.columns * it.rows) })) ?: WidgetSpan(w, h)
}

/** The sizes a widget's menu offers on a home of [columns] across: the settings' sizes that fit, in their order. */
fun widgetSizeChoices(settings: WidgetSettings, columns: Int): List<WidgetSpan> = settings.homeSizes.filter { it.columns in 1..columns.coerceAtLeast(1) && it.rows >= 1 }.distinct()

/** What the phone accepts of a picture an agent fetches from the internet for the home. */
data class AgentImageSettings(
  /** The most it downloads, in bytes. A bigger file is refused. */
  val maxBytes: Int = 12 * 1024 * 1024,
  /** How long it waits to connect and to read, in milliseconds. */
  val timeoutMillis: Int = 10_000,
  /** The longest side the picture is kept at, in pixels. */
  val maxSide: Int = 1600,
  /** The most photos of their own the person is asked to pick in one go. */
  val maxPicks: Int = 10,
)

/** The limits the review of the home measures against. A warning is advice: nothing is refused or moved. */
data class HomeReviewSettings(
  /** Warn when a page has more pieces (widgets, generic pieces, groups, blocks) than this. */
  val maxPiecesPerPage: Int = 6,
  /** Warn when the pieces cover more than this share of a page's cells, from 0 to 1. */
  val maxFill: Double = 0.85,
  /** Warn about a page with nothing on it. */
  val warnEmptyPages: Boolean = true,
)

/** Where a block sits on the first page the first time, in cells. */
data class BlockPlacement(val kind: BlockKind, val row: Int, val col: Int, val width: Int, val height: Int)

/** The smallest and biggest an item may be made, in cells. */
data class ItemSize(val minColumns: Int = 1, val minRows: Int = 1, val maxColumns: Int = Int.MAX_VALUE, val maxRows: Int = Int.MAX_VALUE)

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
  /**
   * The drawer opens with its search focused and the keyboard up, however it is opened (the All apps button, a swipe up,
   * a link, the home line inside an app), so an app is found with no extra tap. Off, it opens to browse.
   */
  val searchOnOpen: Boolean = true,
)


/**
 * The buttons Medra's own bottom bar can hold. Open apps, Home and Back are the three of the bar (docs/DECISIONS.md, "The
 * bottom of the home is a dock and three buttons"); All apps, Conversations, Agents and Settings can be put back by the person.
 */
enum class BarButton { OpenApps, Back, Home, AllApps, Conversations, Agents, Settings }

/**
 * Medra's bottom bar, which takes the place of the system navigation bar while Medra is in front (the system's comes back
 * for a moment with a swipe from the edge). Open apps is Medra's own view of what is open: an app cannot open the system's
 * recents screen without an accessibility service.
 */
data class BarSettings(
  val enabled: Boolean = true,
  /**
   * In order, left to right, as a Samsung S21's three buttons: open apps, home, back (docs/DECISIONS.md, "The bottom of the
   * home is a dock and three buttons"). Conversations and Agents are blocks on the home, the drawer opens with a swipe up on
   * the home, and Ajustes is in the home's menu and in Customize.
   */
  val buttons: List<BarButton> = listOf(BarButton.OpenApps, BarButton.Home, BarButton.Back),
  val heightDp: Int = 48,
  /** Hide the bar while the keyboard is up. */
  val hideWithKeyboard: Boolean = true,
  /** How long Home is held before it opens Medra's field with the microphone. */
  val holdHomeMillis: Int = 450,
  /** Whether a slide up from Home also opens the field; off, only holding Home does (Jose, 2026-10-27). */
  val swipeUpTalks: Boolean = false,
  /** How far, in dp, a finger slides up from Home before it opens the field, when [swipeUpTalks] is on. */
  val swipeUpDp: Int = 30,
  /** How much Home grows while it is held, so the person sees the hold is counted (1 is no growth). */
  val holdScale: Float = 1.18f,
  /** Show once, the first time, a quiet line over Home that says holding it talks to Medra; then never again. */
  val teachHold: Boolean = true,
  /** How long that line stays before it goes by itself. */
  val teachHoldMillis: Int = 6000,
  /** One turn of the dot round Home while an agent works. */
  val workSpinMillis: Int = 1600,
  /** One hop of Home while an agent waits for the person, and how high it hops. */
  val waitHopMillis: Int = 1800,
  val waitHopDp: Float = 4f,
  /**
   * The chat that holding Home opens over the current screen (docs/DECISIONS.md, "Talking to Medra from anywhere stays on
   * the screen"): the most of the screen's height it takes, so what is behind stays in sight.
   */
  val talkHeightShare: Float = 0.62f,
  /** Opened again within this many minutes, the chat over the screen goes on with the same conversation; later it starts a new one. */
  val talkKeepMinutes: Int = 10,
)

/**
 * Open apps: cards you swipe sideways, as a Samsung S21's recents, with the phone's recent apps and what is open inside Medra
 * (its apps, conversations, an agent at work), each as a card of its own (docs/DECISIONS.md).
 */
data class OpenAppsSettings(
  /** How far back, in hours, the phone's own apps count as recent. Reading them needs usage access. */
  val lookBackHours: Int = 24,
  /** The most of the phone's apps shown. */
  val maxPhoneApps: Int = 8,
  /** The most conversations shown: the ones opened in this session first, then the latest ones changed within [recentMinutes]. */
  val maxConversations: Int = 3,
  val recentMinutes: Int = 120,
  /** Whether Medra's own things (its apps, conversations, agents at work) are shown beside the phone's apps. */
  val showMedra: Boolean = true,
  /** The size of a card, in dp. */
  val cardWidthDp: Int = 160,
  val cardHeightDp: Int = 290,
  /** How long a card takes to leave when it is swiped up or all are cleared, and the gap between one and the next. */
  val dismissMillis: Int = 450,
  val clearStaggerMillis: Int = 70,
  /** How far, in dp, a card is pushed up before it leaves when let go; short of it, it goes back. */
  val dismissDp: Int = 80,
  /** A card flung up faster than this, in dp per second, leaves however little it moved. */
  val dismissVelocityDp: Int = 900,
  /**
   * A phone app swiped away has its task removed from the system's recents too, as the phone's own recents do, when
   * Shizuku is ready (the shell's rights). Off, or without Shizuku, only its card goes until the app is used again.
   */
  val removePhoneTasksWithShizuku: Boolean = true,
  /** How much of the surface's tone covers what is behind the cards (0 to 1). */
  val veil: Float = 0.94f,
  /** A card shows a picture of its last screen, as a Samsung's recents do; off, the app's icon. */
  val previews: Boolean = true,
  /** The picture of a Medra screen is kept at this share of the screen's size, so it stays light in memory and on disk. */
  val previewScale: Float = 0.4f,
  /** Its JPEG quality, 1 to 100. */
  val previewQuality: Int = 80,
  /** The phone's other apps show their last screen too when Shizuku is ready (the system's own task snapshot, read with the shell's rights). */
  val phonePreviewsWithShizuku: Boolean = true,
)
