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
  /** The card the assistant prepares for the day. */
  val dayCard: DayCardSettings = DayCardSettings(),
  /** Show the dots that say which page the person is on. */
  val pageDots: Boolean = true,
  /** The size of an app's icon, in dp. */
  val iconSizeDp: Int = 52,
  /** The size of an icon with Customize's "Large icons" on, in dp. The names go then, as on iOS. */
  val largeIconSizeDp: Int = 64,
  /** The tallest a row of cells gets, in dp; a short screen makes it shorter, never taller. */
  val rowHeightDp: Int = 128,
  /** What the first page holds the first time (and after the first version's layout is brought over), cell by cell. */
  val firstPage: List<BlockPlacement> = listOf(
    BlockPlacement(BlockKind.Greeting, 0, 0, 4, 1),
    BlockPlacement(BlockKind.Ask, 1, 0, 4, 1),
    BlockPlacement(BlockKind.DayCard, 2, 0, 4, 1),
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
  /** The strip at the top of the home that holds the edit mode's bar, in dp. It is there at rest too, so the grid never moves. */
  val editBarDp: Int = 52,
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
  /** How many cells one page has. */
  val pageCapacity: Int get() = appColumns.coerceAtLeast(1) * pageRows.coerceAtLeast(1)

  /** The sizes [item] may take, for the resize handles. Icons and folders keep one cell. */
  fun sizes(item: HomeItem): ItemSize = when (item) {
    is HomeItem.Block -> blockRange[item.kind] ?: ItemSize()
    is HomeItem.Widget, is HomeItem.Stack -> widgetRange
    else -> ItemSize(1, 1, 1, 1)
  }
}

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
)

/** The buttons Medra's own bottom bar can hold. Conversations, Agents and Settings are the first level of Medra's own places. */
enum class BarButton { Back, Home, AllApps, Conversations, Agents, Settings }

/**
 * Medra's bottom bar, which takes the place of the system navigation bar while Medra is in front (the system's comes back
 * for a moment with a swipe from the edge). There is no recents button: an app cannot open the recents screen without an
 * accessibility service.
 */
data class BarSettings(
  val enabled: Boolean = true,
  /**
   * In order, left to right, as Samsung's own bar: back on the right, Home in the centre (docs/DECISIONS.md, "The bottom
   * bar and the settings pages"). Conversations and Agents sit beside Home, so they can be reached from anywhere even when
   * their blocks are off the home, and Settings is always one tap away. All apps is not here by default: the drawer opens
   * with a swipe up on the home, and the dock holds its button whenever the bar does not.
   */
  val buttons: List<BarButton> = listOf(BarButton.Conversations, BarButton.Agents, BarButton.Home, BarButton.Settings, BarButton.Back),
  val heightDp: Int = 48,
  /** Hide the bar while the keyboard is up. */
  val hideWithKeyboard: Boolean = true,
)
