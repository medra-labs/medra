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

/** The home kept in line with the phone: the first run, what is installed, Medra's apps, and the file it is kept in. */
class HomeLayoutTest {
  private fun app(n: Int) = AppEntry("App $n", "pkg.$n")
  private fun apps(count: Int) = (1..count).map(::app)
  private fun HomeLayout.ids() = pages.map { p -> p.items.sortedWith(compareBy({ it.row }, { it.col })).map { it.id.removePrefix("pkg.") } }

  /** 2 columns by 2 rows, 2 in the dock, and no blocks on a first page, so only apps are placed. */
  private val small = HomeSettings(appColumns = 2, pageRows = 2, dockSize = 2, firstPage = emptyList())

  @Test
  fun `the first run fills the dock and then the cells in order`() {
    val l = firstRun(apps(7), small)
    assertEquals(listOf("pkg.1", "pkg.2"), l.dock)
    assertEquals(listOf(listOf("3", "4", "5", "6"), listOf("7")), l.ids())
    assertEquals(7, l.known.size)
  }

  @Test
  fun `the first dock leaves Android's Settings out and puts it on the pages, and a dock that has it keeps it`() {
    val settings = AppEntry("Ajustes", "com.android.settings")
    val l = firstRun(listOf(app(1), settings, app(2), app(3)), small)
    assertEquals(listOf("pkg.1", "pkg.2"), l.dock)
    assertEquals(listOf(listOf("com.android.settings", "3")), l.ids())
    // Only the first dock is chosen this way: the person may put it in, and a later reading of the apps leaves it there.
    val kept = reconcile(l.copy(dock = listOf("com.android.settings", "pkg.1")), listOf(app(1), settings, app(2), app(3)))
    assertEquals(listOf("com.android.settings", "pkg.1"), kept.dock)
  }

  @Test
  fun `the first run puts Medra's blocks on the first page and the apps after them`() {
    val l = firstRun(apps(6), HomeSettings(dockSize = 4))
    val first = l.pages.first().items
    // No Ask bar: Medra's field opens by holding Home.
    assertEquals(listOf(BlockKind.Greeting, BlockKind.DayCard, BlockKind.Agents, BlockKind.Away, BlockKind.Recent), first.filter { it.item is HomeItem.Block }.map { (it.item as HomeItem.Block).kind })
    assertEquals(Placed(HomeItem.Block(BlockKind.DayCard), 1, 0, 4, 2), first[1])
    // Until the server says which widget each block is, the home keeps the shape whose blocks move (movedToWidgets).
    assertEquals(BLOCKS_VERSION, l.version)
    // The blocks fill the first page, so the apps after the dock go on the next.
    assertEquals(listOf("pkg.5", "pkg.6"), l.pages[1].items.map { it.id })
  }

  @Test
  fun `the first run can leave the home with only its blocks`() {
    val l = firstRun(apps(3), HomeSettings(fillOnFirstRun = false))
    assertTrue(l.dock.isEmpty())
    assertEquals(1, l.pages.size)
    assertTrue(l.pages.single().items.all { it.item is HomeItem.Block })
    assertEquals(3, l.known.size)
  }

  @Test
  fun `an app installed later takes the first free cell, and a new page when they are all taken`() {
    val l = firstRun(apps(6), small)
    val one = reconcile(l, apps(7))
    assertEquals(listOf(listOf("3", "4", "5", "6"), listOf("7")), one.ids())
    // A free cell left in the middle of a page is taken first.
    val gap = l.remove("pkg.4")
    assertEquals(listOf("3", "8", "5", "6"), reconcile(gap, apps(6) + app(8)).ids().first())
  }

  @Test
  fun `an app that was removed leaves the pages, folders, the dock and what is known`() {
    val l = firstRun(apps(6), small).merge("pkg.4", "pkg.3", "f")
    val gone = reconcile(l, apps(6).filter { it.packageName != "pkg.1" && it.packageName != "pkg.4" })
    assertEquals(listOf("pkg.2"), gone.dock)
    assertFalse("pkg.1" in gone.known)
    // The folder is left with one app, so it is that app again, where the folder was.
    assertEquals(Placed(HomeItem.App("pkg.3"), 0, 0), gone.pages[0].items.first { it.row == 0 && it.col == 0 })
  }

  @Test
  fun `an app the person took off the home stays off when the home is read again`() {
    val l = firstRun(apps(5), small).remove("pkg.3")
    val again = reconcile(l, apps(5))
    assertFalse("pkg.3" in again.placed())
    assertTrue("pkg.3" in again.known)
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
  fun `enter in the drawer search opens the first app found, and nothing before a word is written`() {
    val list = listOf(AppEntry("Tiempo", "a"), AppEntry("Tienda", "b"))
    assertEquals("a", submitted(filterApps(list, "tie"), "tie")?.packageName)
    assertNull(submitted(filterApps(list, "zzz"), "zzz"))
    assertNull(submitted(list, " "))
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
    assertNull(dwell.step(Edge.Right, 900))
    assertEquals(Edge.Right, dwell.step(Edge.Right, 1300))
    assertNull(dwell.step(Edge.None, 1400))
    assertNull(dwell.step(Edge.Left, 1500))
    assertEquals(Edge.Left, dwell.step(Edge.Left, 2200))
  }

  private fun mini(id: String, name: String = id, paused: Boolean = false) = MedraApp(id, name, "notebook-text", "tracker", "Tracker", paused = paused)

  @Test
  fun `a Medra app goes on the home like an installed one, once, and comes off without touching the rest`() {
    val base = firstRun(apps(5), small)
    val l = base.addMiniApp(mini("agua", "Water"))
    val item = l.find(miniHomeId("agua"))!!
    assertEquals(HomeItem.MiniApp("agua", "Water", "notebook-text"), item.item)
    assertTrue(isMiniHomeId(item.id))
    assertEquals(l, l.addMiniApp(mini("agua")))
    assertFalse(miniHomeId("agua") in l.known)
    assertEquals(base, l.remove(miniHomeId("agua")))
    // The dock takes it too, as any app (One UI).
    assertEquals(miniHomeId("agua"), l.toDock(miniHomeId("agua"), 9).dock.last())
  }

  @Test
  fun `reconciling keeps Medra apps while the backend is out of reach, and follows it once it answers`() {
    val l = firstRun(apps(3), small).addMiniApp(mini("agua", "Water")).addMiniApp(mini("gone"))
    assertEquals(2, reconcile(l, apps(3), minis = null).miniApps().size)
    val after = reconcile(l, apps(3), minis = listOf(mini("agua", "Agua")))
    assertEquals(listOf(HomeItem.MiniApp("agua", "Agua", "notebook-text")), after.miniApps())
  }

  @Test
  fun `the home draws a Medra app with its icon and the backend's paused state`() {
    val l = HomeLayout().addMiniApp(mini("agua", "Water")).addMiniApp(mini("te", "Tea"))
    val entries = miniEntries(l, listOf(mini("agua", paused = true), mini("te")))
    assertEquals(AppEntry("Water", miniHomeId("agua"), MiniFace("agua", "notebook-text", paused = true)), entries[miniHomeId("agua")])
    assertEquals(false, entries[miniHomeId("te")]?.mini?.paused)
    assertEquals(false, miniEntries(l, null)[miniHomeId("agua")]?.mini?.paused)
  }

  @Test
  fun `the dock takes an app, and the app comes back from it to a free cell`() {
    val l = firstRun(apps(4), small.copy(dockSize = 1))
    val docked = l.toDock("pkg.2", 2)
    assertEquals(listOf("pkg.1", "pkg.2"), docked.dock)
    assertNull(docked.find("pkg.2"))
    val back = docked.fromDock("pkg.2")
    assertNotNull(back.find("pkg.2"))
    assertFalse("pkg.2" in back.dock)
  }

  @Test
  fun `the layout is kept and read back, and a damaged file is not a crash`() {
    val dir = Files.createTempDirectory("home").toFile()
    val file = File(dir, "home/layout.json")
    val store = JsonHomeStore(file, small)
    assertNull(store.load())
    val l = firstRun(apps(7), HomeSettings()).merge("pkg.6", "pkg.5", "f").copy(look = HomeLook(IconStyle.Tinted, 0xFF5B7A99, largeIcons = true, wallpaper = Wallpaper.Drawn, preset = "ocean", veil = 0.2f))
    store.save(l)
    assertEquals(l, store.load())
    file.writeText("{ not json")
    assertNull(store.load())
    store.save(l)
    assertNotNull(store.load())
    dir.deleteRecursively()
  }

  @Test
  fun `a layout with fields this version does not know is still read`() {
    val text = """{"version":2,"pages":[{"items":[{"item":{"type":"app","packageName":"a"},"row":1,"col":2,"glow":true}]}],"dock":["b"],"known":["a","b"],"future":1}"""
    val l = decodeLayout(text, small)
    assertEquals(listOf("b"), l?.dock)
    assertEquals(Placed(HomeItem.App("a"), 1, 2), l?.pages?.single()?.items?.single())
  }
}
