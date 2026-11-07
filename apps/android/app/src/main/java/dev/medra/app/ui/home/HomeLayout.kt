package dev.medra.app.ui.home

import dev.medra.app.data.AppEntry
import dev.medra.app.data.MedraApp
import dev.medra.app.settings.HomeSettings
import dev.medra.app.settings.ItemSize
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Something on a page of the home: an installed app, an app an agent made (a mini-app), a widget, a folder of apps, a stack
 * of widgets, or one of Medra's own blocks (the Ask bar, the day card...). Where it sits and how big it is belong to [Placed],
 * so nothing here knows about the grid.
 */
@Serializable
sealed interface HomeItem {
  val id: String

  @Serializable
  @SerialName("app")
  data class App(val packageName: String) : HomeItem {
    override val id: String get() = packageName
  }

  /**
   * An app an agent made, by its id on the backend. Its name and icon are kept here too, so the home still draws it when
   * the backend cannot be reached; they follow the backend's whenever its list is read.
   */
  @Serializable
  @SerialName("medra-app")
  data class MiniApp(val app: String, val name: String = "", val icon: String = "layout-grid") : HomeItem {
    override val id: String get() = miniHomeId(app)
  }

  /**
   * A widget the home hosts, by the id the system gave it, from [provider] (a flattened component name). [columns] by [rows]
   * is the size it asked for when it was placed; the size it has now is its [Placed]'s. [app] is the Medra app it shows,
   * when it is one of Medra's app widgets.
   */
  @Serializable
  @SerialName("widget")
  data class Widget(val widgetId: Int, val provider: String, val columns: Int = 4, val rows: Int = 1, val app: String? = null) : HomeItem {
    override val id: String get() = widgetHomeId(widgetId)
  }

  /** Apps (installed or Medra's) kept together in one place. A folder of one app is that app again. */
  @Serializable
  @SerialName("folder")
  data class Folder(val key: String, val name: String = "", val apps: List<HomeItem> = emptyList()) : HomeItem {
    override val id: String get() = FOLDER_PREFIX + key
  }

  /**
   * Several widgets in one place: one shows at a time and a swipe changes it. With [rotate] on, the one shown follows the hour
   * of the day (the day split evenly between them) until the person swipes.
   */
  @Serializable
  @SerialName("stack")
  data class Stack(val key: String, val widgets: List<Widget> = emptyList(), val current: Int = 0, val rotate: Boolean = false) : HomeItem {
    override val id: String get() = STACK_PREFIX + key
  }

  /**
   * One of an app's own shortcuts (Android's LauncherApps shortcuts: "New message", "Navigate home"), pinned on the home from
   * the app's popup. [label] is kept so it still draws while the app's shortcuts cannot be read.
   */
  @Serializable
  @SerialName("shortcut")
  data class Shortcut(val packageName: String, val shortcutId: String, val label: String = "") : HomeItem {
    override val id: String get() = SHORTCUT_PREFIX + packageName + "/" + shortcutId
  }

  /**
   * One of Medra's own pieces, drawn by the home itself. There is at most one of each kind. Only [BlockKind.MedraApps] and
   * [BlockKind.Away] are still drawn this way; the others are kept to read an older file and become a [Piece] as soon as
   * the server says which widget each one is ([movedToWidgets]).
   */
  @Serializable
  @SerialName("block")
  data class Block(val kind: BlockKind) : HomeItem {
    override val id: String get() = BLOCK_PREFIX + kind.name
  }

  /**
   * A widget of Medra's, drawn live from its own program (docs/DECISIONS.md, "Nothing on the home is fixed: every piece is a
   * widget"): [widget] of the app [app] on the server, which may be an app with no screen of its own (a standalone widget,
   * the greeting). The system's widget host has no part in it, so an app can have as many as it likes on the home.
   */
  @Serializable
  @SerialName("piece")
  data class Piece(val app: String, val widget: String = MAIN_WIDGET) : HomeItem {
    override val id: String get() = PIECE_PREFIX + app + "/" + widget

    /** The widget's key on the server, `app/widget`, as `GET /widgets` names it. */
    val key: String get() = "$app/$widget"
  }

  /**
   * A generic piece: one that needs no app and no agent, by its [kind] (`image`) with the named [values] that kind reads
   * (`file`, `fit`). [key] tells two of a kind apart. See [GenericPieces].
   */
  @Serializable
  @SerialName("generic")
  data class Generic(val kind: String, val key: String, val values: Map<String, String> = emptyMap()) : HomeItem {
    override val id: String get() = GENERIC_PREFIX + kind + "/" + key
  }

  /**
   * Pieces kept together in one place, one showing at a time and a swipe changing it: the generic pieces and Medra's own,
   * which a [Stack] (host widgets only) cannot hold. [current] is the one shown. A group left with one piece is that piece.
   */
  @Serializable
  @SerialName("group")
  data class Group(val key: String, val pieces: List<HomeItem> = emptyList(), val current: Int = 0) : HomeItem {
    override val id: String get() = GROUP_PREFIX + key
  }
}

const val GROUP_PREFIX = "group:"
const val GENERIC_PREFIX = "generic:"

/** Changes the values of the generic piece [id] (a text's words, an image's file), keeping the rest of what it holds. */
fun HomeLayout.updateGeneric(id: String, values: Map<String, String>): HomeLayout =
  copy(pages = pages.map { page -> HomePage(page.items.map { p -> if (p.item is HomeItem.Generic && p.id == id) p.copy(item = p.item.copy(values = p.item.values + values)) else p }) })

/** The first widget of an app, the one it always had. */
const val MAIN_WIDGET = "main"

/** Medra's own pieces that can sit on the home like a widget. */
@Serializable
enum class BlockKind { Greeting, Ask, DayCard, Agents, Recent, MedraApps, Away }

/**
 * The key of the server's default widget (`GET /widgets`, `home[].key`) each of Medra's old blocks became. MedraApps and
 * Away have none yet and stay blocks.
 */
val BLOCK_WIDGET_KEYS: Map<BlockKind, String> = mapOf(
  BlockKind.Greeting to "greeting",
  BlockKind.Ask to "ask",
  BlockKind.DayCard to "day",
  BlockKind.Agents to "agents",
  BlockKind.Recent to "recent",
)

/** Whether a block is still drawn by the home itself; the others wait to become their widget. */
val BlockKind.drawnByHome: Boolean get() = this !in BLOCK_WIDGET_KEYS

/** An item at its place on a page: its top left cell ([row], [col]) and how many cells it takes across and down. */
@Serializable
data class Placed(val item: HomeItem, val row: Int, val col: Int, val width: Int = 1, val height: Int = 1) {
  val id: String get() = item.id

  fun overlaps(r: Int, c: Int, w: Int, h: Int): Boolean = row < r + h && r < row + height && col < c + w && c < col + width

  fun covers(r: Int, c: Int): Boolean = r in row until row + height && c in col until col + width
}

@Serializable
data class HomePage(val items: List<Placed> = emptyList())

/** How the icons are drawn: as they come, on a dark tone, tinted with one colour, or as clear glass. */
@Serializable
enum class IconStyle { Default, Dark, Tinted, Clear }

/**
 * How a Medra app's icon looks on the home, in the drawer and in the app's header (docs/DECISIONS.md): its line icon in a
 * neutral circle, white on a tile of the app's colour, or in its colour on a soft tint of it.
 */
@Serializable
enum class AppIconLook { Neutral, Tile, Tint }

/**
 * What is behind the home: the plain surface tone, one of the wallpapers Medra draws with a shader (named by
 * [HomeLook.preset]), or a photo the person picked. Drawn is kept as "Aurora" in the file, its name before there were
 * other drawn wallpapers.
 */
@Serializable
enum class Wallpaper { Plain, @kotlinx.serialization.SerialName("Aurora") Drawn, Photo }

/**
 * How the home looks, which the person changes in Customize. [tint] is an ARGB colour for the tinted style, null for the
 * neutral one. [photo] is the picked photo, copied into the app's own storage. [dim] is how far the photo fades toward the
 * surface tone (0 to 1), so what is on it stays readable. [preset] is the drawn wallpaper's id in
 * `HomeSettings.wallpapers`, [drift] lets it move very slowly (never with less motion), and [veil] fades it toward the surface
 * tone (0 to 1) as [dim] does a photo.
 */
@Serializable
data class HomeLook(
  val iconStyle: IconStyle = IconStyle.Default,
  val tint: Long? = null,
  val largeIcons: Boolean = false,
  val labels: Boolean = true,
  val wallpaper: Wallpaper = Wallpaper.Plain,
  val photo: String? = null,
  val dim: Float = 0.45f,
  val preset: String = "mist",
  val drift: Boolean = true,
  val veil: Float = 0f,
  val appIcons: AppIconLook = AppIconLook.Neutral,
  /** Whether the dock shows under the pages ("Mostrar dock" in the home's settings); hidden, the pages take its room. */
  val dock: Boolean = true,
  /** Whether the Medra page sits left of the first page ("Página de Medra"); null until the person chooses, which leaves it to `MedraPageSettings.on`. */
  val medraPage: Boolean? = null,
)

/**
 * Where the person put things: pages of a free grid of [columns] by [rows] cells, where anything sits at any cell and empty
 * cells stay empty. [known] is every app the home has already seen, so one the person took off the home does not come back
 * by itself, while one installed later is new and does. [knownMinis] does the same for the apps agents make, by their id:
 * null until the home first read the server's list (every app there then counts as seen, so nothing already made fills the
 * home at once), and from then on one not in it is new. [offeredBlocks] are Medra's blocks this home has already been given:
 * a block that came after the home was made goes on it once, the first time it has something to show ([offerBlock]), and
 * one the person took off stays off. [version] says which shape of the file this is (see [migrate]).
 */
@Serializable
data class HomeLayout(
  val version: Int = LAYOUT_VERSION,
  val pages: List<HomePage> = emptyList(),
  val dock: List<String> = emptyList(),
  val known: Set<String> = emptySet(),
  val columns: Int = 4,
  val rows: Int = 6,
  val look: HomeLook = HomeLook(),
  val knownMinis: Set<String>? = null,
  val offeredBlocks: Set<BlockKind> = emptySet(),
  /**
   * The dock's items that are not installed apps (a Medra app, a folder), by the id [dock] names them with. [dock] keeps the
   * order and holds an installed app by its package name alone, as it always did.
   */
  val dockHeld: List<HomeItem> = emptyList(),
)

/**
 * 3: Medra's blocks are widgets ([movedToWidgets]). A file of version 2 is read as it is and moved once the server's
 * widgets are known; 1 is the first version's shape ([LegacyHomeLayout]).
 */
const val LAYOUT_VERSION = 3

/** The version whose blocks wait to become widgets. */
const val BLOCKS_VERSION = 2

private const val MINI_PREFIX = "medra:"
private const val WIDGET_PREFIX = "widget:"
private const val FOLDER_PREFIX = "folder:"
private const val STACK_PREFIX = "stack:"
private const val BLOCK_PREFIX = "block:"
private const val SHORTCUT_PREFIX = "shortcut:"
private const val PIECE_PREFIX = "piece:"

/** The id a Medra app has on the home, apart from any package name (which never has a colon). */
fun miniHomeId(app: String): String = MINI_PREFIX + app

fun isMiniHomeId(id: String): Boolean = id.startsWith(MINI_PREFIX)

fun widgetHomeId(widgetId: Int): String = WIDGET_PREFIX + widgetId

fun isWidgetHomeId(id: String): Boolean = id.startsWith(WIDGET_PREFIX)

fun blockHomeId(kind: BlockKind): String = BLOCK_PREFIX + kind.name

/** Whether the item is drawn as one icon (an app, a Medra app or a folder), which can go in a folder or make one. */
val HomeItem.isIcon: Boolean get() = this is HomeItem.App || this is HomeItem.MiniApp || this is HomeItem.Folder || this is HomeItem.Shortcut

/** Whether the item can sit in the dock: an app (installed or Medra's) or a folder of them. */
val HomeItem.dockable: Boolean get() = this is HomeItem.App || this is HomeItem.MiniApp || this is HomeItem.Folder

/** Whether the item can be made bigger or smaller: widgets (the system's and Medra's), stacks and blocks. */
val HomeItem.resizable: Boolean get() = this is HomeItem.Widget || this is HomeItem.Stack || this is HomeItem.Block || this is HomeItem.Piece || this is HomeItem.Generic || this is HomeItem.Group

/** Every item on the home, the dock's too, folders and stacks opened up, so the ones inside count too. */
fun HomeLayout.allItems(): List<HomeItem> = pages.flatMap { p -> p.items.flatMap { it.item.flatten() } } + dockItems().flatMap { it.flatten() }

/** The dock's items in order: an installed app by its package name, a Medra app or a folder as kept in [HomeLayout.dockHeld]. */
fun HomeLayout.dockItems(): List<HomeItem> = dock.map { id -> dockHeld.firstOrNull { it.id == id } ?: HomeItem.App(id) }

private fun HomeItem.flatten(): List<HomeItem> = when (this) {
  is HomeItem.Folder -> listOf(this) + apps.flatMap { it.flatten() }
  is HomeItem.Stack -> listOf(this) + widgets
  is HomeItem.Group -> listOf(this) + pieces.flatMap { it.flatten() }
  else -> listOf(this)
}

fun HomeLayout.miniApps(): List<HomeItem.MiniApp> = allItems().filterIsInstance<HomeItem.MiniApp>()

fun HomeLayout.widgets(): List<HomeItem.Widget> = allItems().filterIsInstance<HomeItem.Widget>()

fun HomeLayout.blocks(): Set<BlockKind> = allItems().filterIsInstance<HomeItem.Block>().mapTo(HashSet()) { it.kind }

fun HomeLayout.pieces(): List<HomeItem.Piece> = allItems().filterIsInstance<HomeItem.Piece>()

fun HomeLayout.placed(): Set<String> = allItems().mapTo(HashSet()) { it.id } + dock

fun HomeLayout.pageOf(id: String): Int = pages.indexOfFirst { page -> page.items.any { p -> p.item.flatten().any { it.id == id } } }

fun HomeLayout.find(id: String): Placed? = pages.firstNotNullOfOrNull { page -> page.items.firstOrNull { it.id == id } }

/** A folder by its id, on a page or in the dock. */
fun HomeLayout.folder(id: String): HomeItem.Folder? = (find(id)?.item ?: dockHeld.firstOrNull { it.id == id }) as? HomeItem.Folder

/** The widget items that are no longer on the home after a change, so their ids can be given back to the system. */
fun HomeLayout.widgetsGoneIn(next: HomeLayout): List<HomeItem.Widget> {
  val kept = next.widgets().mapTo(HashSet()) { it.widgetId }
  return widgets().filter { it.widgetId !in kept }
}

// ---- The grid ---------------------------------------------------------------------------------------------------------

/** Whether a [w] by [h] item fits at [r], [c] of [page]: inside the grid, and over no item but [except]. */
fun HomeLayout.fits(page: HomePage, r: Int, c: Int, w: Int, h: Int, except: String? = null): Boolean {
  if (r < 0 || c < 0 || w < 1 || h < 1 || r + h > rows || c + w > columns) return false
  return page.items.none { it.id != except && it.overlaps(r, c, w, h) }
}

/** The first place, row by row, where a [w] by [h] item fits on [page], or null when there is none. */
fun HomeLayout.firstFree(page: HomePage, w: Int, h: Int, except: String? = null): Pair<Int, Int>? {
  for (r in 0..rows - h) for (c in 0..columns - w) if (fits(page, r, c, w, h, except)) return r to c
  return null
}

/**
 * The place nearest to [r], [c] in reading order where a [w] by [h] item fits on [page], or null when there is none. Reading
 * order (row by row) is how the eye follows a page, so an item pushed aside moves on to the next free place, as on iOS; one
 * just before it counts as a little further than one just after.
 */
fun HomeLayout.nearestFree(page: HomePage, w: Int, h: Int, r: Int, c: Int, except: String? = null): Pair<Int, Int>? {
  var best: Pair<Int, Int>? = null
  var bestD = Int.MAX_VALUE
  val from = r * columns + c
  for (rr in 0..rows - h) for (cc in 0..columns - w) {
    if (!fits(page, rr, cc, w, h, except)) continue
    val at = rr * columns + cc
    val d = 2 * kotlin.math.abs(at - from) + if (at < from) 1 else 0
    if (d < bestD) { bestD = d; best = rr to cc }
  }
  return best
}

/** Whether an item is the one with [id], or holds it (a folder's app, a stack's widget). */
private fun HomeItem.holds(id: String): Boolean = this.id == id || flatten().any { it.id == id }

private fun HomeLayout.withPage(index: Int, page: HomePage): HomeLayout = copy(pages = pages.toMutableList().also { it[index] = page })

/** Pages with nothing on them go, unless [keep] says not yet (a drag in progress needs the pages to keep their numbers). */
fun HomeLayout.dropEmptyPages(keep: Boolean = false): HomeLayout = if (keep) this else copy(pages = pages.filter { it.items.isNotEmpty() })

/**
 * Puts [item] at the first place with room for [w] by [h], starting at page [from]: the first page with room, or a new page
 * after the last. Something already on the home is left where it is.
 */
fun HomeLayout.place(item: HomeItem, w: Int = 1, h: Int = 1, from: Int = 0): HomeLayout {
  if (find(item.id) != null || (item.isIcon && item.id in placed())) return this
  val ww = w.coerceIn(1, columns)
  val hh = h.coerceIn(1, rows)
  for (i in from.coerceAtLeast(0) until pages.size) {
    val at = firstFree(pages[i], ww, hh) ?: continue
    return withPage(i, HomePage(pages[i].items + Placed(item, at.first, at.second, ww, hh)))
  }
  return copy(pages = pages + HomePage(listOf(Placed(item, 0, 0, ww, hh))))
}

/**
 * Puts [item] where a new app goes on a phone's launcher: the first free place of the last page, or a new page after it
 * when the last is full. Something already on the home is left where it is.
 */
fun HomeLayout.placeAtEnd(item: HomeItem, w: Int = 1, h: Int = 1): HomeLayout = place(item, w, h, from = pages.lastIndex.coerceAtLeast(0))

/** The page a new item should go to first: the one being looked at, or the first when that is not one of the pages. */
fun HomeLayout.placeOnPage(item: HomeItem, w: Int, h: Int, page: Int): HomeLayout = place(item, w, h, from = page.coerceIn(0, pages.size))

/**
 * Moves the item [id] so its top left is at [row], [col] of page [toPage] (one past the last is a new page). What it lands
 * on steps aside to the nearest free places of that page. When there is not room on the page for everything, nothing moves
 * and the layout is returned as it was.
 */
fun HomeLayout.moveTo(id: String, toPage: Int, row: Int, col: Int, keepEmpty: Boolean = false): HomeLayout {
  val from = pages.indexOfFirst { p -> p.items.any { it.id == id } }
  if (from < 0) return this
  val mover = pages[from].items.first { it.id == id }
  val target = toPage.coerceIn(0, pages.size)
  val r = row.coerceIn(0, rows - mover.height)
  val c = col.coerceIn(0, columns - mover.width)
  var l = withPage(from, HomePage(pages[from].items.filter { it.id != id }))
  if (target == l.pages.size) l = l.copy(pages = l.pages + HomePage())
  val placed = l.settle(target, mover.copy(row = r, col = c)) ?: return this
  return placed.dropEmptyPages(keepEmpty)
}

/** Puts [p] on page [index] and moves what it covers to the nearest free places, or null when they do not all fit. */
private fun HomeLayout.settle(index: Int, p: Placed): HomeLayout? {
  if (p.row < 0 || p.col < 0 || p.row + p.height > rows || p.col + p.width > columns) return null
  val page = pages[index]
  val hit = page.items.filter { it.id != p.id && it.overlaps(p.row, p.col, p.width, p.height) }
  var items = page.items.filter { it.id != p.id && it !in hit } + p
  // The bigger ones find their room first, so a widget is not left without one by the icons around it.
  for (h in hit.sortedByDescending { it.width * it.height }) {
    val at = nearestFree(HomePage(items), h.width, h.height, h.row, h.col) ?: return null
    items = items + h.copy(row = at.first, col = at.second)
  }
  return withPage(index, HomePage(items))
}

/**
 * Makes the item [id] [w] by [h] where it is, its top left kept. It never goes outside the grid (it shifts left or up when
 * it has to), and what it grows over steps aside. Null-safe: when there is no room, the layout is returned as it was.
 */
fun HomeLayout.resize(id: String, w: Int, h: Int, sizes: (HomeItem) -> ItemSize = { ItemSize() }, fit: (HomeItem, Int, Int) -> Pair<Int, Int> = { _, a, b -> a to b }): HomeLayout {
  val index = pages.indexOfFirst { p -> p.items.any { it.id == id } }
  if (index < 0) return this
  val p = pages[index].items.first { it.id == id }
  if (!p.item.resizable) return this
  val range = sizes(p.item)
  val (fw, fh) = fit(p.item, w, h)
  val ww = fw.coerceIn(range.minColumns.coerceAtLeast(1), minOf(range.maxColumns, columns))
  val hh = fh.coerceIn(range.minRows.coerceAtLeast(1), minOf(range.maxRows, rows))
  if (ww == p.width && hh == p.height) return this
  val next = p.copy(width = ww, height = hh, col = p.col.coerceAtMost(columns - ww), row = p.row.coerceAtMost(rows - hh))
  return settle(index, next) ?: this
}

/** Whether dropping [dragged] on [onto] would put them together: an icon on an icon makes a folder, a widget on a widget a stack. */
fun canMerge(dragged: HomeItem, onto: HomeItem): Boolean = when {
  dragged.id == onto.id -> false
  (dragged is HomeItem.App || dragged is HomeItem.MiniApp || dragged is HomeItem.Folder) && onto.isIcon && onto !is HomeItem.Shortcut -> true
  (dragged is HomeItem.Widget || dragged is HomeItem.Stack) && (onto is HomeItem.Widget || onto is HomeItem.Stack) -> true
  dragged.groupable && onto.groupable -> true
  else -> false
}

/** Pieces a [HomeItem.Group] can hold: a generic piece, one of Medra's own, or a group. */
val HomeItem.groupable: Boolean get() = this is HomeItem.Generic || this is HomeItem.Piece || this is HomeItem.Group

/**
 * Drops [draggedId] on [ontoId]: two icons become a folder at the place of the one dropped on, an icon dropped on a folder
 * goes in it, and widgets (or stacks) become one stack the same way. [newKey] names a new folder or stack.
 */
fun HomeLayout.merge(draggedId: String, ontoId: String, newKey: String): HomeLayout {
  val dragged = find(draggedId) ?: return this
  val onto = find(ontoId) ?: return this
  if (!canMerge(dragged.item, onto.item)) return this
  fun apps(item: HomeItem): List<HomeItem> = if (item is HomeItem.Folder) item.apps else listOf(item)
  fun widgets(item: HomeItem): List<HomeItem.Widget> = when (item) { is HomeItem.Stack -> item.widgets; is HomeItem.Widget -> listOf(item); else -> emptyList() }
  fun pieces(item: HomeItem): List<HomeItem> = if (item is HomeItem.Group) item.pieces else listOf(item)
  val merged: HomeItem = when (val o = onto.item) {
    is HomeItem.Group -> o.copy(pieces = o.pieces + pieces(dragged.item))
    is HomeItem.Generic, is HomeItem.Piece -> HomeItem.Group(newKey, listOf(o) + pieces(dragged.item))
    is HomeItem.Folder -> o.copy(apps = o.apps + apps(dragged.item))
    is HomeItem.Stack -> o.copy(widgets = o.widgets + widgets(dragged.item))
    is HomeItem.Widget -> HomeItem.Stack(newKey, listOf(o) + widgets(dragged.item))
    else -> HomeItem.Folder(newKey, (dragged.item as? HomeItem.Folder)?.name.orEmpty(), listOf(o) + apps(dragged.item))
  }
  return replace(ontoId, merged).removeTop(draggedId)
}

/** Puts [item] in the place of the top level item [id], with its place and size. */
private fun HomeLayout.replace(id: String, item: HomeItem): HomeLayout =
  copy(pages = pages.map { page -> HomePage(page.items.map { if (it.id == id) it.copy(item = item) else it }) })

private fun HomeLayout.removeTop(id: String): HomeLayout = copy(pages = pages.map { page -> HomePage(page.items.filter { it.id != id }) })

/**
 * Takes [id] off the home: a top level item, an app out of a folder, or a widget out of a stack. A folder or stack left with
 * one thing becomes that thing, and one left with nothing goes. An installed app stays installed and stays in the drawer.
 */
fun HomeLayout.remove(id: String): HomeLayout {
  val inDock = id in dock
  // A folder in the dock loses the app the same way; one left with one app is that app, in the folder's place.
  var held = dockHeld.filter { it.id != id }
  var order = dock - id
  for (f in held.filterIsInstance<HomeItem.Folder>()) {
    val left = Placed(f, 0, 0).without(id)?.item
    if (left == f) continue
    held = held - f
    if (left == null) order = order - f.id
    else {
      order = order.map { if (it == f.id) left.id else it }
      if (left !is HomeItem.App) held = held + left
    }
  }
  val next = copy(
    dock = order,
    dockHeld = held,
    pages = pages.map { page -> HomePage(page.items.mapNotNull { p -> if (p.id == id) null else p.without(id) }) },
  )
  return if (next == this && !inDock) this else next.dropEmptyPages()
}

private fun Placed.without(id: String): Placed? = when (val i = item) {
  is HomeItem.Folder -> if (i.apps.none { it.id == id }) this else i.apps.filter { it.id != id }.let { rest ->
    when (rest.size) { 0 -> null; 1 -> copy(item = rest.single()); else -> copy(item = i.copy(apps = rest)) }
  }
  is HomeItem.Stack -> if (i.widgets.none { it.id == id }) this else i.widgets.filter { it.id != id }.let { rest ->
    when (rest.size) { 0 -> null; 1 -> copy(item = rest.single()); else -> copy(item = i.copy(widgets = rest, current = i.current.coerceIn(0, rest.lastIndex))) }
  }
  is HomeItem.Group -> if (i.pieces.none { it.id == id }) this else i.pieces.filter { it.id != id }.let { rest ->
    when (rest.size) { 0 -> null; 1 -> copy(item = rest.single()); else -> copy(item = i.copy(pieces = rest, current = i.current.coerceIn(0, rest.lastIndex))) }
  }
  else -> this
}

/** Takes an app out of its folder and puts it on the home, on the folder's page when it has room. */
fun HomeLayout.takeOutOfFolder(folderId: String, appId: String): HomeLayout {
  val page = pages.indexOfFirst { p -> p.items.any { it.id == folderId } }
  if (page < 0) {
    // A folder in the dock: the app goes to the first free place of the pages.
    val docked = dockHeld.firstOrNull { it.id == folderId } as? HomeItem.Folder ?: return this
    val app = docked.apps.firstOrNull { it.id == appId } ?: return this
    return remove(appId).place(app, 1, 1)
  }
  val folder = pages[page].items.first { it.id == folderId }.item as? HomeItem.Folder ?: return this
  val app = folder.apps.firstOrNull { it.id == appId } ?: return this
  return remove(appId).let { l -> l.place(app, 1, 1, from = l.pageOf(folderId).takeIf { it >= 0 } ?: page.coerceAtMost(l.pages.size)) }
}

/** Takes a widget out of its stack and puts it on the home at the stack's size, on the stack's page when it has room. */
fun HomeLayout.takeOutOfStack(stackId: String, widgetId: String): HomeLayout {
  val p = find(stackId) ?: return this
  val stack = p.item as? HomeItem.Stack ?: return this
  val widget = stack.widgets.firstOrNull { it.id == widgetId } ?: return this
  val page = pageOf(stackId)
  return remove(widgetId).let { l -> l.place(widget, p.width, p.height, from = l.pageOf(stackId).takeIf { it >= 0 } ?: page) }
}

/** Takes a piece out of its group and puts it on the home at the group's size, on the group's page when it has room. */
fun HomeLayout.takeOutOfGroup(groupId: String, pieceId: String): HomeLayout {
  val p = find(groupId) ?: return this
  val group = p.item as? HomeItem.Group ?: return this
  val piece = group.pieces.firstOrNull { it.id == pieceId } ?: return this
  val page = pageOf(groupId)
  return remove(pieceId).let { l -> l.place(piece, p.width, p.height, from = l.pageOf(groupId).takeIf { it >= 0 } ?: page) }
}

/** Shows the [index]th piece of a group. */
fun HomeLayout.showInGroup(groupId: String, index: Int): HomeLayout {
  val group = find(groupId)?.item as? HomeItem.Group ?: return this
  return replace(groupId, group.copy(current = index.coerceIn(0, (group.pieces.size - 1).coerceAtLeast(0))))
}

/** Shows the [index]th widget of a stack. */
fun HomeLayout.showInStack(stackId: String, index: Int): HomeLayout {
  val stack = find(stackId)?.item as? HomeItem.Stack ?: return this
  return replace(stackId, stack.copy(current = index.coerceIn(0, (stack.widgets.size - 1).coerceAtLeast(0))))
}

fun HomeLayout.setRotate(stackId: String, on: Boolean): HomeLayout {
  val stack = find(stackId)?.item as? HomeItem.Stack ?: return this
  return replace(stackId, stack.copy(rotate = on))
}

fun HomeLayout.renameFolder(folderId: String, name: String): HomeLayout {
  val folder = find(folderId)?.item as? HomeItem.Folder
    ?: return copy(dockHeld = dockHeld.map { if (it.id == folderId && it is HomeItem.Folder) it.copy(name = name) else it })
  return replace(folderId, folder.copy(name = name))
}

/** Which of a stack's widgets shows at [hour] when it rotates by the time of day: the day split evenly between them. */
fun rotationIndex(count: Int, hour: Int): Int = if (count <= 0) 0 else ((hour.coerceIn(0, 23) * count) / 24).coerceIn(0, count - 1)

/** The widget a stack shows now: the hour's when it rotates, the one the person swiped to when it does not. */
fun HomeItem.Stack.shown(hour: Int): Int = if (rotate) rotationIndex(widgets.size, hour) else current.coerceIn(0, (widgets.size - 1).coerceAtLeast(0))

/**
 * Lays the layout on a grid of [columns] by [rows]: what is still inside stays where it is, and what no longer fits (the grid
 * got smaller) is placed again at the nearest free place, on a later page when its own has no room.
 */
fun HomeLayout.fitGrid(columns: Int, rows: Int): HomeLayout {
  val cols = columns.coerceAtLeast(1)
  val rws = rows.coerceAtLeast(1)
  if (cols == this.columns && rws == this.rows && pages.all { p -> p.items.all { it.row + it.height <= rws && it.col + it.width <= cols } }) return this
  var l = copy(columns = cols, rows = rws, pages = pages.map { page -> HomePage(page.items.filter { it.row + it.height <= rws && it.col + it.width <= cols }) })
  val spilled = pages.flatMapIndexed { i, page -> page.items.filter { it.row + it.height > rws || it.col + it.width > cols }.map { i to it } }
  for ((i, p) in spilled) {
    val w = p.width.coerceAtMost(cols)
    val h = p.height.coerceAtMost(rws)
    val at = l.nearestFree(l.pages[i], w, h, p.row.coerceAtMost(rws - h), p.col.coerceAtMost(cols - w))
    l = if (at != null) l.withPage(i, HomePage(l.pages[i].items + p.copy(row = at.first, col = at.second, width = w, height = h))) else l.place(p.item, w, h, from = i + 1)
  }
  return l
}

// ---- Keeping it in line with the phone ------------------------------------------------------------------------------

/** The first page as the settings lay it, then the apps after the dock, from the next free place on. */
fun firstRun(installed: List<AppEntry>, settings: HomeSettings): HomeLayout {
  val sorted = installed.distinctBy { it.packageName }
  val known = sorted.mapTo(LinkedHashSet()) { it.packageName }
  // The first page holds the settings' blocks in their cells, so the apps flow after them; each becomes its widget once the
  // server says which one it is (movedToWidgets), the same way an older home's blocks do.
  var l = HomeLayout(version = BLOCKS_VERSION, known = known, columns = settings.appColumns.coerceAtLeast(1), rows = settings.pageRows.coerceAtLeast(1), look = settings.look)
  l = l.withFirstPage(settings)
  if (!settings.fillOnFirstRun) return l
  val dock = sorted.filter { it.packageName !in settings.dockLeavesOut }.take(settings.dockSize.coerceAtLeast(0)).map { it.packageName }
  l = l.copy(dock = dock)
  for (app in sorted.filter { it.packageName !in dock }) l = l.place(HomeItem.App(app.packageName), from = 0)
  return l
}

/** A page made of the blocks the settings lay out first, put in front of the others (only what fits the grid). */
private fun HomeLayout.withFirstPage(settings: HomeSettings): HomeLayout {
  var page = HomePage()
  for (b in settings.firstPage) {
    val w = b.width.coerceIn(1, columns)
    val h = b.height.coerceIn(1, rows)
    if (fits(page, b.row, b.col, w, h)) page = HomePage(page.items + Placed(HomeItem.Block(b.kind), b.row, b.col, w, h))
  }
  val offered = offeredBlocks + settings.firstPage.map { it.kind }
  return if (page.items.isEmpty()) copy(offeredBlocks = offered) else copy(pages = listOf(page) + pages, offeredBlocks = offered)
}

/** The layout of the first version, kept to read a file it wrote: pages in order, Today in front and not among them. */
@Serializable
data class LegacyHomeLayout(
  val pages: List<List<HomeItem>> = emptyList(),
  val dock: List<String> = emptyList(),
  val known: Set<String> = emptySet(),
  val columns: Int = 4,
)

/**
 * Turns the first version's layout into this one with nothing lost: Today's pieces become the first page of blocks, and each
 * old page of apps and widgets keeps its order, laid row by row as it was drawn, on a page of its own.
 */
fun migrate(old: LegacyHomeLayout, settings: HomeSettings): HomeLayout {
  val cols = settings.appColumns.coerceAtLeast(1)
  val rws = settings.pageRows.coerceAtLeast(1)
  var l = HomeLayout(version = BLOCKS_VERSION, dock = old.dock, known = old.known, columns = cols, rows = rws, look = settings.look).withFirstPage(settings)
  for (items in old.pages) {
    val start = l.pages.size
    l = l.copy(pages = l.pages + HomePage())
    for (item in items) {
      val (w, h) = if (item is HomeItem.Widget) item.columns.coerceIn(1, cols) to item.rows.coerceIn(1, rws) else 1 to 1
      l = l.place(item, w, h, from = start)
    }
  }
  return l.dropEmptyPages()
}

/**
 * Which of Medra's widgets a system-hosted widget on Medra's home is now, for [movedToWidgets]: the old Ask and day widgets
 * (by their providers) become the home's default `ask` and `day` widgets, and an app's widget becomes that app's first
 * widget when it was written for the app (only those are drawn live; a template's snapshot widget stays the system's).
 * Anything else, or one whose app is not known, is null and stays as it is.
 */
fun systemWidgetPiece(w: HomeItem.Widget, list: dev.medra.app.data.WidgetsList, appProvider: String, askProvider: String, dayProvider: String): HomeItem.Piece? {
  val key = when (w.provider) {
    askProvider -> "ask"
    dayProvider -> "day"
    else -> null
  }
  if (key != null) return list.home.firstOrNull { it.key == key }?.let { HomeItem.Piece(it.app, it.widget) }
  if (w.provider != appProvider) return null
  val app = w.app?.takeIf { it.isNotBlank() } ?: return null
  return list.of("$app/$MAIN_WIDGET")?.takeIf { it.written }?.let { HomeItem.Piece(app, MAIN_WIDGET) }
}

/** One of the home's default widgets as the server lists them (`GET /widgets`, `home[]`): its [key] and which widget it is. */
data class HomeDefault(val key: String, val app: String, val widget: String = MAIN_WIDGET, val columns: Int = 4, val rows: Int = 1)

/**
 * The one move from Medra's blocks to widgets, for a home kept from before and for a new one alike (docs/DECISIONS.md,
 * "Nothing on the home is fixed: every piece is a widget"). Each block that became a widget ([BLOCK_WIDGET_KEYS]) turns into
 * the server's widget for its key ([defaults]) in the same cell and at the same size. One whose widget the person took away
 * on the server ([removed]) goes; one the server has not made yet (it makes its defaults at start, and one that failed is
 * made at the next) keeps its cell and waits, and the home stays at [BLOCKS_VERSION] until it is moved too, so a block is
 * never lost because the server was behind. [system] says which of Medra's widgets a system-hosted one on the home is, when
 * it is one Medra now draws itself (an app's written widget, the old Ask and day widgets): it becomes that widget in its
 * place, and its system id is given back by the home. MedraApps and Away stay blocks, and a system widget inside a stack
 * stays as it is. The dock and every app are left as they are. Done once: a layout of [LAYOUT_VERSION] is returned as it is.
 */
fun HomeLayout.movedToWidgets(defaults: List<HomeDefault>, removed: Set<String> = emptySet(), system: (HomeItem.Widget) -> HomeItem.Piece? = { null }): HomeLayout {
  if (version >= LAYOUT_VERSION) return this
  val byKey = defaults.associateBy { it.key }
  val seen = HashSet<String>()
  var waiting = false
  fun moved(item: HomeItem): HomeItem? {
    val next = when (item) {
      is HomeItem.Block -> {
        val key = BLOCK_WIDGET_KEYS[item.kind] ?: return item
        val found = byKey[key] ?: return if (key in removed) null else item.also { waiting = true }
        HomeItem.Piece(found.app, found.widget)
      }
      is HomeItem.Widget -> system(item) ?: return item
      else -> return item
    }
    // Two old pieces that are the same widget now (an app's widget placed twice): the first keeps it, the other stays as it was.
    return if (seen.add(next.id)) next else item.takeIf { it is HomeItem.Widget }
  }
  val pages = pages.map { page -> HomePage(page.items.mapNotNull { p -> moved(p.item)?.let { p.copy(item = it) } }) }
  return copy(version = if (waiting) version else LAYOUT_VERSION, pages = pages).dropEmptyPages()
}

/**
 * Takes off the home a widget only when it is known to be gone, and nothing else: the one way a read of the widgets
 * changes the home, so it never touches the dock or an app. A widget missing from [list] is not gone by that alone: the
 * server leaves out an app it could not read at that moment, one that is paused or still being made, and a list can come
 * back partial. So a widget goes when the server read its app and that app has other widgets but not this one (the widget
 * was taken away), or when its app was deleted ([deleted]) and the list no longer has it. Any other widget stays and
 * waits, as one does that is not made yet.
 */
fun HomeLayout.retirePieces(list: dev.medra.app.data.WidgetsList, deleted: Set<String> = emptySet()): HomeLayout {
  val keys = list.keys
  val read = list.widgets.mapTo(HashSet()) { it.app }
  fun gone(piece: HomeItem.Piece): Boolean = piece.key !in keys && (piece.app in read || piece.app in deleted)
  val next = copy(pages = pages.map { page -> HomePage(page.items.filter { p -> (p.item as? HomeItem.Piece)?.let { !gone(it) } ?: true }) })
  return if (next == this) this else next.dropEmptyPages()
}

/**
 * Brings a saved layout up to date with what is installed: what was removed leaves (from folders too), and what is new (never
 * seen before) goes at the first free place. An app the person took off the home stays off. [minis] are the Medra apps the
 * backend has: one that was deleted leaves, and the others take its latest name and icon. Null (the backend was not reached)
 * keeps every Medra app as it is. A Medra app the home has not seen before is new: with [placeNewMinis] on it goes at the
 * end of the home ([placeAtEnd]); one the person took off stays off, as it stays among the seen. [widgets] are the ids the
 * system still has; null keeps every widget. Medra's own widgets are not decided here ([retirePieces]).
 */
fun reconcile(layout: HomeLayout, installed: List<AppEntry>, minis: List<MedraApp>? = null, widgets: Set<Int>? = null, placeNewMinis: Boolean = true): HomeLayout {
  val present = installed.mapTo(LinkedHashSet()) { it.packageName }
  val byId = minis?.associateBy { it.id }
  fun keepWidget(w: HomeItem.Widget): Boolean = (widgets == null || w.widgetId in widgets) && (w.app == null || byId == null || w.app in byId)
  fun keep(item: HomeItem): HomeItem? =
    when (item) {
      is HomeItem.App -> item.takeIf { it.id in present }
      is HomeItem.MiniApp -> if (byId == null) item else byId[item.app]?.let { item.copy(name = it.name, icon = it.icon) }
      is HomeItem.Widget -> item.takeIf(::keepWidget)
      is HomeItem.Folder -> item.apps.mapNotNull(::keep).let { rest -> when (rest.size) { 0 -> null; 1 -> rest.single(); else -> item.copy(apps = rest) } }
      is HomeItem.Stack -> item.widgets.filter(::keepWidget).let { rest -> when (rest.size) { 0 -> null; 1 -> rest.single(); else -> item.copy(widgets = rest, current = item.current.coerceIn(0, rest.lastIndex)) } }
      is HomeItem.Shortcut -> item.takeIf { it.packageName in present }
      is HomeItem.Block -> item
      is HomeItem.Piece -> item
      is HomeItem.Generic -> item
      is HomeItem.Group -> item.pieces.mapNotNull(::keep).let { rest -> when (rest.size) { 0 -> null; 1 -> rest.single(); else -> item.copy(pieces = rest, current = item.current.coerceIn(0, rest.lastIndex)) } }
    }
  val docked = layout.dockItems().mapNotNull(::keep).filter { it.dockable }
  var out = layout.copy(
    pages = layout.pages.map { page -> HomePage(page.items.mapNotNull { p -> keep(p.item)?.let { p.copy(item = it) } }) },
    dock = docked.map { it.id },
    dockHeld = docked.filter { it !is HomeItem.App },
    known = layout.known.filterTo(LinkedHashSet()) { it in present },
  )
  for (pkg in present) if (pkg !in out.known) out = out.addToHome(pkg)
  if (minis != null) out = out.seeMinis(minis, placeNewMinis)
  return out.dropEmptyPages()
}

/**
 * Brings the record of seen Medra apps in line with the server's [minis]: the first time, every app listed counts as seen
 * and nothing moves; after that, one not seen yet is placed at the end of the home when [place] says so, and is seen from
 * then on either way. An app the server no longer has is forgotten, so one made later under its id is new again.
 */
fun HomeLayout.seeMinis(minis: List<MedraApp>, place: Boolean): HomeLayout {
  val seen = knownMinis ?: return copy(knownMinis = minis.mapTo(LinkedHashSet()) { it.id })
  val listed = minis.mapTo(HashSet()) { it.id }
  var out = copy(knownMinis = seen.filterTo(LinkedHashSet()) { it in listed })
  for (app in minis) {
    if (app.id in out.knownMinis.orEmpty()) continue
    if (place) out = out.placeAtEnd(HomeItem.MiniApp(app.id, app.name, app.icon))
    out = out.copy(knownMinis = out.knownMinis.orEmpty() + app.id)
  }
  return out
}

/** Puts an app that is not placed at the first free place, from the first page on. */
fun HomeLayout.addToHome(id: String, page: Int = 0): HomeLayout = addItem(HomeItem.App(id), page).layout.let { it.copy(known = it.known + id) }

/** Puts a Medra app on the home, like an installed one. */
fun HomeLayout.addMiniApp(app: MedraApp, page: Int = 0): HomeLayout = addItem(HomeItem.MiniApp(app.id, app.name, app.icon), page).layout

/** Puts a widget on the home at the size it asked for, on the first page with room from [page] on. */
fun HomeLayout.addWidget(widget: HomeItem.Widget, page: Int = 0): HomeLayout = addItem(widget, page).layout

/** Puts one of Medra's blocks on the home at [size], unless it is there already. */
fun HomeLayout.addBlock(kind: BlockKind, size: Pair<Int, Int>, page: Int = 0): HomeLayout = addItem(HomeItem.Block(kind), page, size = size).layout

/**
 * Gives the home a block it has not been given yet (one Medra added after the home was made, such as "while you were
 * away"), at the first free place from the first page on. Once given it is never given again, so a block the person took
 * off stays off.
 */
fun HomeLayout.offerBlock(kind: BlockKind, size: Pair<Int, Int>): HomeLayout =
  when {
    kind in offeredBlocks -> this
    kind in blocks() -> copy(offeredBlocks = offeredBlocks + kind)
    else -> place(HomeItem.Block(kind), size.first, size.second, from = 0).let { it.copy(offeredBlocks = it.offeredBlocks + kind) }
  }

/**
 * Puts [id] in the dock at [at] (the end when null), as on One UI: an installed app, a Medra app or a folder, from a page,
 * a folder, the drawer, or the dock itself (which only changes its place there). A widget, a stack, a block or a shortcut
 * stays where it is, and so does everything when the dock is full. An app named by its package that is on no page yet (the
 * drawer) goes straight in.
 */
fun HomeLayout.toDock(id: String, dockSize: Int, at: Int? = null): HomeLayout {
  if (id in dock) return moveInDock(id, at ?: dock.lastIndex)
  val item = find(id)?.item ?: allItems().firstOrNull { it.id == id } ?: if (id.contains(':')) return this else HomeItem.App(id)
  return toDockItem(item, dockSize, at)
}

/** [toDock] for an item that may be on no page yet (a Medra app dragged from the drawer). */
fun HomeLayout.toDockItem(item: HomeItem, dockSize: Int, at: Int? = null): HomeLayout {
  if (item.id in dock) return moveInDock(item.id, at ?: dock.lastIndex)
  if (!item.dockable || dock.size >= dockSize) return this
  val l = remove(item.id)
  val index = (at ?: l.dock.size).coerceIn(0, l.dock.size)
  return l.copy(
    dock = l.dock.toMutableList().also { it.add(index, item.id) },
    dockHeld = if (item is HomeItem.App) l.dockHeld else l.dockHeld + item,
    known = if (item is HomeItem.App) l.known + item.id else l.known,
    knownMinis = if (item is HomeItem.MiniApp) l.knownMinis?.plus(item.app) else l.knownMinis,
  )
}

/** Moves a dock item to [to], the others closing up round it. */
fun HomeLayout.moveInDock(id: String, to: Int): HomeLayout {
  val from = dock.indexOf(id)
  if (from < 0) return this
  val list = dock.toMutableList().also { it.removeAt(from) }
  list.add(to.coerceIn(0, list.size), id)
  return if (list == dock) this else copy(dock = list)
}

/** Takes an item out of the dock and onto the first free place of the pages. */
fun HomeLayout.fromDock(id: String): HomeLayout {
  if (id !in dock) return this
  val item = dockItems().first { it.id == id }
  return copy(dock = dock - id, dockHeld = dockHeld.filter { it.id != id }).addItem(item).layout
}

// ---- Adding -----------------------------------------------------------------------------------------------------------

/** What putting something on the home came to: the layout, and whether it is now there (false: no room, or not allowed). */
data class Added(val layout: HomeLayout, val placed: Boolean)

/**
 * The one way anything is put on the pages, from wherever it comes (the drawer's Add to home and a drag out of it, the
 * widget picker, an app's popup, Medra's own apps, the system's install): an installed app, a Medra app, a shortcut, a
 * widget or a block. With [at] it goes at that cell of [page] (what is there steps aside, or it goes to the nearest free
 * place of that page); without, at the first free place from [page] on, or on a new page after the last. An app already on
 * the home is moved there instead of drawn twice, the dock included; a block that is already there stays.
 */
fun HomeLayout.addItem(item: HomeItem, page: Int = 0, at: Pair<Int, Int>? = null, size: Pair<Int, Int> = 1 to 1): Added {
  val (w, h) = when (item) {
    is HomeItem.Widget -> item.columns to item.rows
    else -> size
  }
  // Something already on the home moves to where it was dropped, out of a folder or the dock if it was there; without a
  // place to go to, it stays where it is.
  val existing = find(item.id)
  if (at == null && (existing != null || (item.isIcon && item.id in placed()))) return Added(this, true)
  var base = this
  if (existing == null && item.id in placed()) base = remove(item.id)
  val seen = when (item) {
    is HomeItem.App -> base.copy(known = base.known + item.id)
    is HomeItem.MiniApp -> base.copy(knownMinis = base.knownMinis?.plus(item.app))
    else -> base
  }
  if (at != null) {
    val target = page.coerceIn(0, seen.pages.size)
    val moved = if (existing != null) seen.moveTo(item.id, target, at.first, at.second) else null
    if (moved != null && moved != seen) return Added(moved, true)
    if (existing == null) {
      val withPage = if (target == seen.pages.size) seen.copy(pages = seen.pages + HomePage()) else seen
      val ww = w.coerceIn(1, columns)
      val hh = h.coerceIn(1, rows)
      val p = Placed(item, at.first.coerceIn(0, rows - hh), at.second.coerceIn(0, columns - ww), ww, hh)
      withPage.settle(target, p)?.let { return Added(it.dropEmptyPages(), true) }
      withPage.nearestFree(withPage.pages[target], ww, hh, p.row, p.col)?.let { (r, c) ->
        return Added(withPage.withPage(target, HomePage(withPage.pages[target].items + p.copy(row = r, col = c))), true)
      }
      return Added(this, false)
    }
    return Added(this, false)
  }
  val next = seen.place(item, w, h, from = page)
  return Added(next, next.find(item.id) != null)
}

/** Takes an item out of the dock and puts it at a cell of a page, as a drag out of the dock does. */
fun HomeLayout.fromDockTo(id: String, page: Int, row: Int, col: Int): HomeLayout {
  if (id !in dock) return this
  val item = dockItems().first { it.id == id }
  val out = copy(dock = dock - id, dockHeld = dockHeld.filter { it.id != id }).addItem(item, page, row to col)
  return if (out.placed) out.layout else this
}

/**
 * Makes a folder of [ids] (apps, Medra apps or folders), at the place of the first one that is on a page, as One UI's
 * Select and Create folder do. Fewer than two that can go in a folder change nothing.
 */
fun HomeLayout.group(ids: List<String>, newKey: String): HomeLayout {
  val icons = ids.distinct().mapNotNull { find(it) }.filter { it.item.dockable }
  if (icons.size < 2) return this
  var l = merge(icons[1].id, icons[0].id, newKey)
  val folder = if (icons[0].item is HomeItem.Folder) icons[0].id else HomeItem.Folder(newKey).id
  for (p in icons.drop(2)) l = l.merge(p.id, folder, newKey)
  return l
}

// ---- Pages ------------------------------------------------------------------------------------------------------------

/** An empty page after the last, which the zoomed-out view's "+" adds. It goes again once a change leaves it empty. */
fun HomeLayout.addPage(): HomeLayout = copy(pages = pages + HomePage())

/** Takes page [index] off, with what is on it (an app stays installed and in the drawer). */
fun HomeLayout.removePage(index: Int): HomeLayout = if (index !in pages.indices) this else copy(pages = pages.filterIndexed { i, _ -> i != index })

/** Moves page [from] to [to], the others closing up round it. */
fun HomeLayout.movePage(from: Int, to: Int): HomeLayout {
  if (from !in pages.indices) return this
  val list = pages.toMutableList()
  val page = list.removeAt(from)
  list.add(to.coerceIn(0, list.size), page)
  return copy(pages = list)
}

/**
 * Makes the item [id] [w] by [h] with its top left at [row], [col], as a handle on any of its four edges does: within its
 * range and the grid, what it grows over stepping aside. When there is no room, nothing changes.
 */
fun HomeLayout.resizeTo(id: String, row: Int, col: Int, w: Int, h: Int, sizes: (HomeItem) -> ItemSize = { ItemSize() }): HomeLayout {
  val index = pages.indexOfFirst { p -> p.items.any { it.id == id } }
  if (index < 0) return this
  val p = pages[index].items.first { it.id == id }
  if (!p.item.resizable) return this
  val range = sizes(p.item)
  val ww = w.coerceIn(range.minColumns.coerceAtLeast(1), minOf(range.maxColumns, columns))
  val hh = h.coerceIn(range.minRows.coerceAtLeast(1), minOf(range.maxRows, rows))
  val next = p.copy(width = ww, height = hh, col = col.coerceIn(0, columns - ww), row = row.coerceIn(0, rows - hh))
  if (next == p) return this
  return settle(index, next) ?: this
}

/** One cell in a direction, for TalkBack's move actions: the item goes there if it fits, pushing what is there aside. */
fun HomeLayout.nudge(id: String, dRow: Int, dCol: Int): HomeLayout {
  val page = pages.indexOfFirst { p -> p.items.any { it.id == id } }
  if (page < 0) return this
  val p = pages[page].items.first { it.id == id }
  val r = p.row + dRow
  val c = p.col + dCol
  return when {
    c < 0 && page > 0 -> moveTo(id, page - 1, p.row, columns - p.width).takeIf { it != this } ?: this
    c + p.width > columns && dCol > 0 -> moveTo(id, page + 1, p.row, 0)
    r < 0 || r + p.height > rows || c < 0 -> this
    else -> moveTo(id, page, r, c)
  }
}

// ---- Gestures -------------------------------------------------------------------------------------------------------

/** The cell under a point [x], [y] of a page's grid [width] by [height], with [columns] by [rows] cells. */
fun cellAt(x: Float, y: Float, width: Float, height: Float, columns: Int, rows: Int): Pair<Int, Int> {
  val c = (x / (width / columns.coerceAtLeast(1))).toInt().coerceIn(0, columns - 1)
  val r = (y / (height / rows.coerceAtLeast(1))).toInt().coerceIn(0, rows - 1)
  return r to c
}

/**
 * Where an item being dragged would go: its top left is the finger less where it was held ([grabX], [grabY] from the item's
 * own top left), rounded to the nearest cell and kept inside the grid.
 */
fun dropCell(x: Float, y: Float, grabX: Float, grabY: Float, cellW: Float, cellH: Float, w: Int, h: Int, columns: Int, rows: Int): Pair<Int, Int> {
  val c = Math.round((x - grabX) / cellW.coerceAtLeast(1f)).coerceIn(0, (columns - w).coerceAtLeast(0))
  val r = Math.round((y - grabY) / cellH.coerceAtLeast(1f)).coerceIn(0, (rows - h).coerceAtLeast(0))
  return r to c
}

/** The size, in cells, a resize handle dragged by [dx], [dy] pixels gives an item that was [w] by [h]. */
fun resizedSpan(w: Int, h: Int, dx: Float, dy: Float, cellW: Float, cellH: Float): Pair<Int, Int> =
  (w + Math.round(dx / cellW.coerceAtLeast(1f))).coerceAtLeast(1) to (h + Math.round(dy / cellH.coerceAtLeast(1f))).coerceAtLeast(1)

/** The four handles round a held widget or block, one in the middle of each edge, as on One UI. */
enum class ResizeEdge { Left, Top, Right, Bottom }

/** A place and size on the grid: its top left cell and how many cells it takes across and down. */
data class Span(val row: Int, val col: Int, val width: Int, val height: Int)

/**
 * Where [p] is and how big while its [edge] handle has been dragged [dx], [dy] pixels: the opposite edge stays put, the
 * size moves by whole cells inside [range] and the grid of [columns] by [rows].
 */
fun edgeResized(p: Placed, edge: ResizeEdge, dx: Float, dy: Float, cellW: Float, cellH: Float, range: ItemSize, columns: Int, rows: Int): Span {
  val minW = range.minColumns.coerceAtLeast(1)
  val maxW = minOf(range.maxColumns, columns)
  val minH = range.minRows.coerceAtLeast(1)
  val maxH = minOf(range.maxRows, rows)
  val stepX = Math.round(dx / cellW.coerceAtLeast(1f))
  val stepY = Math.round(dy / cellH.coerceAtLeast(1f))
  return when (edge) {
    ResizeEdge.Right -> Span(p.row, p.col, (p.width + stepX).coerceIn(minW, maxOf(minW, minOf(maxW, columns - p.col))), p.height)
    ResizeEdge.Bottom -> Span(p.row, p.col, p.width, (p.height + stepY).coerceIn(minH, maxOf(minH, minOf(maxH, rows - p.row))))
    ResizeEdge.Left -> {
      val right = p.col + p.width
      val w = (p.width - stepX).coerceIn(minW, maxOf(minW, minOf(maxW, right)))
      Span(p.row, (right - w).coerceAtLeast(0), w, p.height)
    }
    ResizeEdge.Top -> {
      val bottom = p.row + p.height
      val h = (p.height - stepY).coerceIn(minH, maxOf(minH, minOf(maxH, bottom)))
      Span((bottom - h).coerceAtLeast(0), p.col, p.width, h)
    }
  }
}

enum class Edge { None, Left, Right }

/** Whether [x] is in the strip of [zone] at the left or right edge of a [width]. */
fun edgeOf(x: Float, width: Float, zone: Float): Edge = when {
  x < zone -> Edge.Left
  x > width - zone -> Edge.Right
  else -> Edge.None
}

/** Turns the page once an icon has waited [dwellMillis] in an edge strip, and again after another wait if it stays. */
class EdgeDwell(private val dwellMillis: Long) {
  private var edge = Edge.None
  private var since = 0L

  /** The edge to turn toward, or null while there is nothing to do yet. */
  fun step(now: Edge, nowMillis: Long): Edge? {
    if (now == Edge.None) { edge = Edge.None; return null }
    if (now != edge) { edge = now; since = nowMillis; return null }
    if (nowMillis - since < dwellMillis) return null
    since = nowMillis
    return now
  }

  fun reset() { edge = Edge.None }
}

/** The apps whose name holds [query], ignoring case and accents; all of them when the query is empty. */
fun filterApps(apps: List<AppEntry>, query: String): List<AppEntry> {
  val q = fold(query.trim())
  return if (q.isEmpty()) apps else apps.filter { fold(it.label).contains(q) }
}

/** The app Enter opens in the drawer's search: the first one found, once something is written. */
fun submitted(shown: List<AppEntry>, query: String): AppEntry? = if (query.isBlank()) null else shown.firstOrNull()

private val marks = Regex("\\p{M}+")

private fun fold(s: String): String = marks.replace(java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD), "")
