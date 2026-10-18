package dev.medra.app.ui.home

import dev.medra.app.data.AppEntry
import dev.medra.app.data.MedraApp
import dev.medra.app.settings.HomeSettings
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Something on a page of the home: an installed app, or an app an agent made (a mini-app). A widget is another case here
 * later (with its own `@SerialName`), so a page holds items, not apps, and nothing that places or moves them has to change.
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
}

private const val MINI_PREFIX = "medra:"

/** The id a Medra app has on the home, apart from any package name (which never has a colon). */
fun miniHomeId(app: String): String = MINI_PREFIX + app

fun isMiniHomeId(id: String): Boolean = id.startsWith(MINI_PREFIX)

fun HomeLayout.miniApps(): List<HomeItem.MiniApp> = pages.flatten().filterIsInstance<HomeItem.MiniApp>()

/**
 * Where the person put things. The first page of the screen is Medra's Today page and is not here: [pages] are the pages
 * of apps after it, so the number of pages follows what was placed. [known] is every app the home has already seen, so one
 * the person took off the home does not come back by itself, while one installed later is new and does.
 */
@Serializable
data class HomeLayout(
  val pages: List<List<HomeItem>> = emptyList(),
  val dock: List<String> = emptyList(),
  val known: Set<String> = emptySet(),
)

fun HomeLayout.placed(): Set<String> = pages.flatten().mapTo(HashSet()) { it.id } + dock

fun HomeLayout.pageOf(id: String): Int = pages.indexOfFirst { page -> page.any { it.id == id } }

/**
 * Sets the layout right: an app twice keeps its first place, a page over [capacity] pushes its last items onto the head
 * of the next page, and (unless [dropEmpty] is off, which a drag in progress needs so the pages do not shift under the
 * finger) empty pages go.
 */
fun HomeLayout.normalized(capacity: Int, dropEmpty: Boolean = true): HomeLayout {
  val cap = capacity.coerceAtLeast(1)
  val seen = HashSet<String>()
  val dock = dock.filter { seen.add(it) }
  val pages = pages.map { page -> page.filter { seen.add(it.id) }.toMutableList() }.toMutableList()
  var i = 0
  while (i < pages.size) {
    if (pages[i].size > cap) {
      val spill = pages[i].subList(cap, pages[i].size).toList()
      repeat(spill.size) { pages[i].removeAt(pages[i].lastIndex) }
      if (i + 1 == pages.size) pages.add(mutableListOf())
      pages[i + 1].addAll(0, spill)
    }
    i++
  }
  return copy(pages = if (dropEmpty) pages.filter { it.isNotEmpty() } else pages, dock = dock)
}

/** The very first layout: the dock takes the first apps in order and the pages the rest, or nothing is placed at all. */
fun firstRun(installed: List<AppEntry>, settings: HomeSettings): HomeLayout {
  val sorted = installed.distinctBy { it.packageName }
  val known = sorted.mapTo(LinkedHashSet()) { it.packageName }
  if (!settings.fillOnFirstRun) return HomeLayout(known = known)
  val dock = sorted.take(settings.dockSize.coerceAtLeast(0)).map { it.packageName }
  val rest = sorted.drop(dock.size).map { HomeItem.App(it.packageName) }
  return HomeLayout(pages = rest.chunked(settings.pageCapacity), dock = dock, known = known).normalized(settings.pageCapacity)
}

/**
 * Brings a saved layout up to date with what is installed: what was removed leaves, and what is new (never seen before)
 * goes at the end of the last page that has room. An app the person took off the home stays off. [minis] are the Medra
 * apps the backend has: one that was deleted leaves, and the others take its latest name and icon. Null (the backend was
 * not reached) keeps every Medra app as it is.
 */
fun reconcile(layout: HomeLayout, installed: List<AppEntry>, capacity: Int, minis: List<MedraApp>? = null): HomeLayout {
  val present = installed.mapTo(LinkedHashSet()) { it.packageName }
  val byId = minis?.associateBy { it.id }
  fun keep(item: HomeItem): HomeItem? =
    when (item) {
      is HomeItem.App -> item.takeIf { it.id in present }
      is HomeItem.MiniApp -> if (byId == null) item else byId[item.app]?.let { item.copy(name = it.name, icon = it.icon) }
    }
  var out = layout.copy(
    pages = layout.pages.map { page -> page.mapNotNull(::keep) },
    dock = layout.dock.filter { it in present },
    known = layout.known.filterTo(LinkedHashSet()) { it in present },
  )
  for (pkg in present) if (pkg !in out.known) out = out.addToHome(pkg, capacity).copy(known = out.known + pkg)
  return out.normalized(capacity)
}

/** Puts an app that is not placed at the end of the last page that has room, or on a new page. */
fun HomeLayout.addToHome(id: String, capacity: Int): HomeLayout = if (id in placed()) this else addItem(HomeItem.App(id), capacity).let { it.copy(known = it.known + id) }

/** Puts a Medra app on the home, like an installed one, at the end of the last page that has room. */
fun HomeLayout.addMiniApp(app: MedraApp, capacity: Int): HomeLayout = addItem(HomeItem.MiniApp(app.id, app.name, app.icon), capacity)

private fun HomeLayout.addItem(item: HomeItem, capacity: Int): HomeLayout {
  if (item.id in placed()) return this
  val last = pages.lastOrNull()
  val next = if (last != null && last.size < capacity) pages.dropLast(1) + listOf(last + item) else pages + listOf(listOf(item))
  return copy(pages = next).normalized(capacity)
}

/** Takes an app off the home (page or dock). It stays installed and stays in the drawer. */
fun HomeLayout.removeFromHome(id: String, capacity: Int): HomeLayout =
  copy(pages = pages.map { page -> page.filter { it.id != id } }, dock = dock - id).normalized(capacity)

/**
 * Moves an app to [toIndex] of page [toPage], from wherever it is (a page or the dock). A [toPage] one past the last is a
 * new page. A full page pushes its last app onto the next. With [dropEmpty] off the pages keep their numbers, which a drag
 * in progress needs.
 */
fun HomeLayout.move(id: String, toPage: Int, toIndex: Int, capacity: Int, dropEmpty: Boolean = true): HomeLayout {
  val item = pages.flatten().firstOrNull { it.id == id } ?: if (id in dock) HomeItem.App(id) else return this
  val stripped = pages.map { page -> page.filter { it.id != id } }.toMutableList()
  val p = toPage.coerceIn(0, stripped.size)
  if (p == stripped.size) stripped.add(emptyList())
  stripped[p] = stripped[p].toMutableList().also { it.add(toIndex.coerceIn(0, it.size), item) }
  return copy(pages = stripped, dock = dock - id).normalized(capacity, dropEmpty)
}

/** One place earlier (-1) or later (1) in the order of the home's pages, crossing to the next page at the ends. */
fun HomeLayout.shift(id: String, delta: Int, capacity: Int): HomeLayout {
  val page = pageOf(id)
  if (page < 0) return this
  val at = pages[page].indexOfFirst { it.id == id }
  val to = at + delta
  return when {
    to in pages[page].indices -> move(id, page, to, capacity)
    to < 0 && page > 0 -> move(id, page - 1, pages[page - 1].size, capacity)
    to >= pages[page].size && page < pages.lastIndex -> move(id, page + 1, 0, capacity)
    else -> this
  }
}

/** Puts an app in the dock, if it has room. */
fun HomeLayout.toDock(id: String, dockSize: Int, capacity: Int): HomeLayout {
  // The dock holds installed apps only: it keeps their package names, with nothing to draw a Medra app by.
  if (id in dock || dock.size >= dockSize || isMiniHomeId(id)) return this
  return copy(pages = pages.map { page -> page.filter { it.id != id } }, dock = dock + id, known = known + id).normalized(capacity)
}

/** Takes an app out of the dock and onto the end of the pages. */
fun HomeLayout.fromDock(id: String, capacity: Int): HomeLayout = if (id !in dock) this else copy(dock = dock - id).addToHome(id, capacity)

/**
 * Which place of a page the finger is over: [x] and [y] from the page's top left, the page [width] wide with [columns] by
 * [rows] places of [rowHeight], and [count] apps on it that are not the one being moved. It never goes past the end.
 */
fun slotAt(x: Float, y: Float, width: Float, rowHeight: Float, columns: Int, rows: Int, count: Int): Int {
  val col = (x / (width / columns.coerceAtLeast(1))).toInt().coerceIn(0, columns - 1)
  val row = (y / rowHeight.coerceAtLeast(1f)).toInt().coerceIn(0, rows - 1)
  return (row * columns + col).coerceIn(0, count.coerceAtLeast(0))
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

private val marks = Regex("\\p{M}+")

private fun fold(s: String): String = marks.replace(java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD), "")
