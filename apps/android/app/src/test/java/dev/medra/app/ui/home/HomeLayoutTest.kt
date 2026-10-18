package dev.medra.app.ui.home

import dev.medra.app.data.AppEntry
import dev.medra.app.data.MedraApp
import dev.medra.app.data.MiniFace
import dev.medra.app.settings.HomeSettings
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutTest {
  private fun app(n: Int) = AppEntry("App $n", "pkg.$n")
  private fun apps(count: Int) = (1..count).map(::app)
  private fun page(vararg n: Int) = n.map { HomeItem.App("pkg.$it") }
  private fun HomeLayout.ids() = pages.map { p -> p.map { it.id.removePrefix("pkg.").toInt() } }

  /** 2 columns by 2 rows: 4 to a page, 2 in the dock. */
  private val small = HomeSettings(appColumns = 2, pageRows = 2, dockSize = 2)

  @Test
  fun `the first run fills the dock and then the pages in order`() {
    val l = firstRun(apps(11), small)
    assertEquals(listOf("pkg.1", "pkg.2"), l.dock)
    assertEquals(listOf(listOf(3, 4, 5, 6), listOf(7, 8, 9, 10), listOf(11)), l.ids())
    assertEquals(11, l.known.size)
  }

  @Test
  fun `the first run can leave the home empty`() {
    val l = firstRun(apps(5), small.copy(fillOnFirstRun = false))
    assertTrue(l.pages.isEmpty())
    assertTrue(l.dock.isEmpty())
    assertEquals(5, l.known.size)
  }

  @Test
  fun `an app installed later goes after the last one, and a new page when the last is full`() {
    val l = firstRun(apps(6), small) // dock 1,2; page 3,4,5,6
    val next = reconcile(l, apps(6) + app(7), small.pageCapacity)
    assertEquals(listOf(listOf(3, 4, 5, 6), listOf(7)), next.ids())
    val more = reconcile(next, apps(8), small.pageCapacity)
    assertEquals(listOf(listOf(3, 4, 5, 6), listOf(7, 8)), more.ids())
  }

  @Test
  fun `an app that was removed leaves the pages, the dock and what is known`() {
    val l = firstRun(apps(6), small)
    val next = reconcile(l, apps(6).filter { it.packageName != "pkg.4" && it.packageName != "pkg.1" }, small.pageCapacity)
    assertEquals(listOf(listOf(3, 5, 6)), next.ids())
    assertEquals(listOf("pkg.2"), next.dock)
    assertFalse("pkg.4" in next.known)
    // Installed again, it is new and comes back at the end.
    val back = reconcile(next, apps(6), small.pageCapacity)
    assertEquals(listOf(listOf(3, 5, 6, 1), listOf(4)), back.ids())
  }

  @Test
  fun `an app the person took off the home stays off when the home is read again`() {
    val l = firstRun(apps(6), small).removeFromHome("pkg.5", small.pageCapacity)
    assertEquals(listOf(listOf(3, 4, 6)), l.ids())
    val again = reconcile(l, apps(6), small.pageCapacity)
    assertEquals(listOf(listOf(3, 4, 6)), again.ids())
    // It can be put back from the drawer.
    assertEquals(listOf(3, 4, 6, 5), again.addToHome("pkg.5", small.pageCapacity).ids()[0])
  }

  @Test
  fun `a page that loses all its apps goes and the number of pages follows`() {
    val l = HomeLayout(pages = listOf(page(1, 2), page(3)))
    assertEquals(listOf(listOf(1, 2)), l.removeFromHome("pkg.3", 4).ids())
    assertTrue(l.removeFromHome("pkg.3", 4).removeFromHome("pkg.1", 4).removeFromHome("pkg.2", 4).pages.isEmpty())
  }

  @Test
  fun `moving inside a page reorders it`() {
    val l = HomeLayout(pages = listOf(page(1, 2, 3, 4)))
    assertEquals(listOf(listOf(2, 3, 1, 4)), l.move("pkg.1", 0, 2, 4).ids())
    assertEquals(listOf(listOf(4, 1, 2, 3)), l.move("pkg.4", 0, 0, 4).ids())
  }

  @Test
  fun `moving across pages pushes the last app of a full page on`() {
    val l = HomeLayout(pages = listOf(page(1, 2), page(3, 4, 5, 6)))
    val moved = l.move("pkg.1", 1, 1, 4)
    assertEquals(listOf(listOf(2), listOf(3, 1, 4, 5), listOf(6)), moved.ids())
  }

  @Test
  fun `dropping on the page after the last starts a new page`() {
    val l = HomeLayout(pages = listOf(page(1, 2)))
    assertEquals(listOf(listOf(1), listOf(2)), l.move("pkg.2", 1, 0, 4).ids())
    // Moving the only app of a page to a new one leaves no empty page behind...
    assertEquals(listOf(listOf(2), listOf(1)), HomeLayout(pages = listOf(page(1), page(2))).move("pkg.1", 2, 0, 4).ids())
    // ...but while a drag is going on the pages keep their numbers.
    assertEquals(listOf(emptyList<Int>(), listOf(2), listOf(1)), HomeLayout(pages = listOf(page(1), page(2))).move("pkg.1", 2, 0, 4, dropEmpty = false).ids())
  }

  @Test
  fun `an app from the dock can be dropped on a page, and goes back with the dock`() {
    val l = HomeLayout(pages = listOf(page(3)), dock = listOf("pkg.1", "pkg.2"))
    val moved = l.move("pkg.1", 0, 0, 4)
    assertEquals(listOf(listOf(1, 3)), moved.ids())
    assertEquals(listOf("pkg.2"), moved.dock)
    val docked = moved.toDock("pkg.3", 2, 4)
    assertEquals(listOf("pkg.2", "pkg.3"), docked.dock)
    assertEquals(listOf(listOf(1)), docked.ids())
    assertEquals(docked, docked.toDock("pkg.1", 2, 4)) // the dock is full
    assertEquals(listOf(listOf(1, 3)), docked.fromDock("pkg.3", 4).ids())
  }

  @Test
  fun `shifting steps one place and crosses to the next page at the end`() {
    val l = HomeLayout(pages = listOf(page(1, 2), page(3, 4)))
    assertEquals(listOf(listOf(2, 1), listOf(3, 4)), l.shift("pkg.1", 1, 4).ids())
    assertEquals(listOf(listOf(1), listOf(2, 3, 4)), l.shift("pkg.2", 1, 4).ids())
    assertEquals(listOf(listOf(1, 2, 3), listOf(4)), l.shift("pkg.3", -1, 4).ids())
    assertEquals(l, l.shift("pkg.1", -1, 4)) // already first
  }

  @Test
  fun `normalizing drops repeats and spills a page that is over`() {
    val l = HomeLayout(pages = listOf(page(1, 2, 3, 4, 5), page(2, 6)), dock = listOf("pkg.1")).normalized(2)
    assertEquals(listOf("pkg.1"), l.dock)
    assertEquals(listOf(listOf(2, 3), listOf(4, 5), listOf(6)), l.ids())
  }

  @Test
  fun `a place is found from the finger and never goes past the end`() {
    // 4 columns of 100 and rows of 100, 6 apps on the page.
    assertEquals(0, slotAt(10f, 10f, 400f, 100f, 4, 5, 6))
    assertEquals(3, slotAt(399f, 50f, 400f, 100f, 4, 5, 6))
    assertEquals(5, slotAt(150f, 150f, 400f, 100f, 4, 5, 6))
    assertEquals(6, slotAt(390f, 490f, 400f, 100f, 4, 5, 6))
    assertEquals(0, slotAt(-30f, -20f, 400f, 100f, 4, 5, 6))
  }

  @Test
  fun `an icon turns the page only after waiting at an edge`() {
    assertEquals(Edge.Left, edgeOf(10f, 1000f, 40f))
    assertEquals(Edge.Right, edgeOf(990f, 1000f, 40f))
    assertEquals(Edge.None, edgeOf(500f, 1000f, 40f))
    val dwell = EdgeDwell(600)
    assertNull(dwell.step(Edge.Right, 0))
    assertNull(dwell.step(Edge.Right, 400))
    assertEquals(Edge.Right, dwell.step(Edge.Right, 650))
    assertNull(dwell.step(Edge.Right, 900)) // waits again before the next page
    assertEquals(Edge.Right, dwell.step(Edge.Right, 1300))
    assertNull(dwell.step(Edge.None, 1400))
    assertNull(dwell.step(Edge.Left, 1500)) // a new edge starts the wait over
    assertEquals(Edge.Left, dwell.step(Edge.Left, 2200))
  }

  @Test
  fun `the drawer search ignores case and accents`() {
    val list = listOf(AppEntry("Cámara", "a"), AppEntry("Calendar", "b"), AppEntry("Maps", "c"))
    assertEquals(listOf("a", "b"), filterApps(list, "CA").map { it.packageName })
    assertEquals(listOf("a"), filterApps(list, "camara").map { it.packageName })
    assertEquals(3, filterApps(list, "  ").size)
    assertTrue(filterApps(list, "zzz").isEmpty())
  }

  @Test
  fun `the layout is kept and read back, and a damaged file is not a crash`() {
    val dir = Files.createTempDirectory("home").toFile()
    val file = File(dir, "home/layout.json")
    val store = JsonHomeStore(file)
    assertNull(store.load())
    val l = firstRun(apps(7), small)
    store.save(l)
    assertEquals(l, store.load())
    file.writeText("{ not json")
    assertNull(store.load())
    store.save(l)
    assertNotNull(store.load())
    dir.deleteRecursively()
  }

  @Test
  fun `a layout from a newer version with fields we do not know is still read`() {
    val dir = Files.createTempDirectory("home").toFile()
    val file = File(dir, "layout.json").also { it.writeText("""{"pages":[[{"type":"app","packageName":"a"}]],"dock":["b"],"known":["a","b"],"future":1}""") }
    val l = JsonHomeStore(file).load()
    assertEquals(listOf("b"), l?.dock)
    assertEquals(HomeItem.App("a"), l?.pages?.single()?.single())
    dir.deleteRecursively()
  }

  private fun mini(id: String, name: String = id, paused: Boolean = false) = MedraApp(id, name, "notebook-text", "tracker", "Tracker", paused = paused)

  @Test
  fun `a Medra app goes on the home like an installed one, once, and comes off without touching the rest`() {
    val l = firstRun(apps(5), small).addMiniApp(mini("agua", "Water"), small.pageCapacity)
    val item = l.pages.last().last()
    assertEquals(HomeItem.MiniApp("agua", "Water", "notebook-text"), item)
    assertEquals(miniHomeId("agua"), item.id)
    assertTrue(isMiniHomeId(item.id))
    assertEquals(l, l.addMiniApp(mini("agua"), small.pageCapacity))
    // It is not a package, so it never joins what the home has seen installed.
    assertFalse(miniHomeId("agua") in l.known)
    val off = l.removeFromHome(miniHomeId("agua"), small.pageCapacity)
    assertEquals(firstRun(apps(5), small), off)
  }

  @Test
  fun `a Medra app moves between pages like an app and stays out of the dock`() {
    val cap = small.pageCapacity
    val l = firstRun(apps(6), small).addMiniApp(mini("agua"), cap)
    val moved = l.move(miniHomeId("agua"), 0, 0, cap)
    assertEquals(miniHomeId("agua"), moved.pages[0][0].id)
    assertEquals(moved, moved.toDock(miniHomeId("agua"), small.dockSize + 1, cap))
  }

  @Test
  fun `reconciling keeps Medra apps while the backend is out of reach, and follows it once it answers`() {
    val cap = small.pageCapacity
    val l = firstRun(apps(3), small).addMiniApp(mini("agua", "Water"), cap).addMiniApp(mini("gone"), cap)
    assertEquals(2, reconcile(l, apps(3), cap, minis = null).miniApps().size)
    val after = reconcile(l, apps(3), cap, minis = listOf(mini("agua", "Agua")))
    assertEquals(listOf(HomeItem.MiniApp("agua", "Agua", "notebook-text")), after.miniApps())
    // The installed apps are reconciled as before.
    assertEquals(l.pages.flatten().filterIsInstance<HomeItem.App>(), after.pages.flatten().filterIsInstance<HomeItem.App>())
  }

  @Test
  fun `the home draws a Medra app with its icon and the backend's paused state`() {
    val l = HomeLayout().addMiniApp(mini("agua", "Water"), 4).addMiniApp(mini("te", "Tea"), 4)
    val entries = miniEntries(l, listOf(mini("agua", paused = true), mini("te")))
    assertEquals(AppEntry("Water", miniHomeId("agua"), MiniFace("agua", "notebook-text", paused = true)), entries[miniHomeId("agua")])
    assertEquals(false, entries[miniHomeId("te")]?.mini?.paused)
    // Unknown (the backend never answered), it is drawn as kept, not paused.
    assertEquals(false, miniEntries(l, null)[miniHomeId("agua")]?.mini?.paused)
    assertEquals(listOf(listOf("Water", "Tea")), HomeModel(l, entries).pages().map { p -> p.map { it.label } })
  }

  @Test
  fun `both kinds of item are kept and read back`() {
    val dir = Files.createTempDirectory("home").toFile()
    val store = JsonHomeStore(File(dir, "layout.json"))
    val l = firstRun(apps(2), small).addMiniApp(mini("agua", "Water"), small.pageCapacity)
    store.save(l)
    assertEquals(l, store.load())
    assertTrue(File(dir, "layout.json").readText().contains("\"medra-app\""))
    dir.deleteRecursively()
  }
}
