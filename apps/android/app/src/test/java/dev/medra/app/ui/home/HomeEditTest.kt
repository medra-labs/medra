package dev.medra.app.ui.home

import dev.medra.app.data.AppEntry
import dev.medra.app.data.MedraApp
import dev.medra.app.settings.HomeSettings
import dev.medra.app.settings.ItemSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The editing One UI does, on the layout: one way of adding for every kind, the dock taking any app or folder and giving it
 * back, the zoomed-out view's pages, a widget resized from any edge, and Select's folder.
 */
class HomeEditTest {
  private val grid = HomeLayout(columns = 4, rows = 6)
  private fun app(n: Int) = HomeItem.App("pkg.$n")
  private fun HomeLayout.at(id: String): Triple<Int, Int, Int>? = find(id)?.let { Triple(pageOf(id), it.row, it.col) }

  /** Every kind that can be added, as it comes from wherever it is added. */
  private val kinds: Map<String, HomeItem> = mapOf(
    "phone app" to HomeItem.App("com.maps"),
    "Medra app" to HomeItem.MiniApp("agua", "Agua", "droplet"),
    "shortcut" to HomeItem.Shortcut("com.maps", "home", "Ir a casa"),
    "widget" to HomeItem.Widget(7, "com.clock/.Big", 2, 2),
    "block" to HomeItem.Block(BlockKind.Recent),
  )

  @Test
  fun `every kind is added the same way, to the first free place or to the cell it was let go on`() {
    val start = grid.place(app(1))
    for ((name, item) in kinds) {
      val first = start.addItem(item)
      assertTrue(name, first.placed)
      assertEquals(name, 0, first.layout.pageOf(item.id))
      // A phone app is placed like a Medra one (the bug was that only Medra's could be): nothing but the room decides.
      val dropped = start.addItem(item, page = 0, at = 3 to 1)
      assertTrue(name, dropped.placed)
      assertEquals(name, Triple(0, 3, 1), dropped.layout.at(item.id))
      // On the cell of something else, that one steps aside.
      val onApp = start.addItem(item, page = 0, at = 0 to 0)
      assertEquals(name, Triple(0, 0, 0), onApp.layout.at(item.id))
      assertTrue(name, onApp.layout.find("pkg.1") != null)
      // Dropped past the last page, it starts a new one.
      assertEquals(name, 1, start.addItem(item, page = 1, at = 0 to 0).layout.pageOf(item.id))
    }
  }

  @Test
  fun `an app already on the home is moved where it is dropped, never drawn twice`() {
    val l = grid.place(app(1)).place(app(2))
    assertTrue(l.addItem(app(1)).layout == l)
    val moved = l.addItem(app(1), 0, 4 to 3).layout
    assertEquals(Triple(0, 4, 3), moved.at("pkg.1"))
    assertEquals(1, moved.allItems().count { it.id == "pkg.1" })
    // From the dock, too: it leaves the dock for the cell.
    val docked = l.toDock("pkg.2", 4)
    val out = docked.addItem(app(2), 0, 5 to 0).layout
    assertFalse("pkg.2" in out.dock)
    assertEquals(Triple(0, 5, 0), out.at("pkg.2"))
  }

  @Test
  fun `the old ways of adding all go through the one way`() {
    val l = grid.addToHome("com.maps").addMiniApp(MedraApp("agua", "Agua", "layout-grid", "tracker", "Tracker")).addWidget(HomeItem.Widget(7, "p/q", 2, 2)).addBlock(BlockKind.Agents, 4 to 1)
    for (id in listOf("com.maps", miniHomeId("agua"), widgetHomeId(7), blockHomeId(BlockKind.Agents))) assertEquals(id, 0, l.pageOf(id))
    assertTrue("com.maps" in l.known)
    // A block that is there is not added again.
    assertEquals(l, l.addBlock(BlockKind.Agents, 4 to 1))
  }

  @Test
  fun `the dock takes any app or folder, in its place, and gives it back`() {
    val folder = HomeItem.Folder("f", "Juegos", listOf(app(3), app(4)))
    var l = grid.place(app(1)).place(HomeItem.MiniApp("agua", "Agua")).place(folder)
    l = l.toDock("pkg.1", 4).toDock(miniHomeId("agua"), 4, at = 0).toDock(folder.id, 4, at = 1)
    assertEquals(listOf(miniHomeId("agua"), folder.id, "pkg.1"), l.dock)
    assertTrue(l.pages.isEmpty())
    assertEquals(listOf(HomeItem.MiniApp("agua", "Agua"), folder, app(1)), l.dockItems())
    // What is inside a folder in the dock counts as on the home.
    assertTrue("pkg.3" in l.placed())
    // Along the dock.
    l = l.moveInDock("pkg.1", 0)
    assertEquals(listOf("pkg.1", miniHomeId("agua"), folder.id), l.dock)
    // A widget, a block or a shortcut does not go in, nor anything once it is full.
    assertEquals(l, l.toDockItem(HomeItem.Widget(9, "p/q"), 4))
    assertEquals(l, l.toDockItem(HomeItem.Block(BlockKind.Agents), 4))
    assertEquals(l, l.toDockItem(HomeItem.Shortcut("a", "b"), 4))
    assertEquals(l, l.toDockItem(app(9), 3))
    // From the drawer, an app on no page goes straight in.
    assertEquals("pkg.9", l.toDockItem(app(9), 4, at = 4).dock.last())
    // Out onto a cell, and out to the first free place.
    val out = l.fromDockTo(folder.id, 0, 2, 2)
    assertEquals(Triple(0, 2, 2), out.at(folder.id))
    assertFalse(folder.id in out.dock)
    assertTrue(out.dockHeld.none { it.id == folder.id })
    assertEquals(0, l.fromDock(miniHomeId("agua")).pageOf(miniHomeId("agua")))
  }

  @Test
  fun `taking an app off the home takes it out of a folder in the dock too`() {
    val folder = HomeItem.Folder("f", "", listOf(app(3), app(4), app(5)))
    val l = grid.place(folder).toDock(folder.id, 4)
    val one = l.remove("pkg.3")
    assertEquals(listOf(app(4), app(5)), (one.dockHeld.single() as HomeItem.Folder).apps)
    // Left with one app, the folder is that app, in its place.
    val last = one.remove("pkg.4")
    assertEquals(listOf("pkg.5"), last.dock)
    assertTrue(last.dockHeld.isEmpty())
  }

  @Test
  fun `the dock keeps its Medra apps and folders when the phone is read again, and drops what is gone`() {
    val folder = HomeItem.Folder("f", "", listOf(app(1), app(2)))
    val l = grid.place(folder).toDock(folder.id, 4).toDockItem(HomeItem.MiniApp("agua", "Agua"), 4).toDockItem(app(3), 4)
    val installed = listOf(AppEntry("1", "pkg.1"), AppEntry("2", "pkg.2"))
    val next = reconcile(l, installed, minis = listOf(MedraApp("agua", "Agua 2", "layout-grid", "tracker", "Tracker")))
    assertEquals(listOf(folder.id, miniHomeId("agua")), next.dock)
    assertEquals("Agua 2", (next.dockItems()[1] as HomeItem.MiniApp).name)
    val text = encodeLayout(next)
    assertEquals(next, decodeLayout(text, HomeSettings()))
  }

  @Test
  fun `the zoomed-out view adds, removes and moves pages`() {
    val l = grid.place(app(1)).place(HomeItem.Widget(1, "p/q", 4, 6), 4, 6).place(app(2), from = 1)
    assertEquals(3, l.pages.size)
    assertEquals(4, l.addPage().pages.size)
    assertTrue(l.addPage().pages.last().items.isEmpty())
    val gone = l.removePage(1)
    assertNull(gone.find(widgetHomeId(1)))
    assertEquals(2, gone.pages.size)
    val moved = l.movePage(0, 2)
    assertEquals(2, moved.pageOf("pkg.1"))
    assertEquals(0, moved.pageOf(widgetHomeId(1)))
    assertEquals(l, l.removePage(9))
  }

  @Test
  fun `a widget is resized from any of its four edges, the opposite one staying`() {
    val p = Placed(HomeItem.Widget(1, "p/q"), 2, 1, 2, 2)
    val range = ItemSize(1, 1, 4, 6)
    assertEquals(Span(2, 1, 3, 2), edgeResized(p, ResizeEdge.Right, 100f, 0f, 100f, 100f, range, 4, 6))
    assertEquals(Span(2, 0, 3, 2), edgeResized(p, ResizeEdge.Left, -100f, 0f, 100f, 100f, range, 4, 6))
    assertEquals(Span(1, 1, 2, 3), edgeResized(p, ResizeEdge.Top, 0f, -100f, 100f, 100f, range, 4, 6))
    assertEquals(Span(2, 1, 2, 4), edgeResized(p, ResizeEdge.Bottom, 0f, 220f, 100f, 100f, range, 4, 6))
    // Never past the grid or the range, nor smaller than one cell.
    assertEquals(Span(2, 1, 3, 2), edgeResized(p, ResizeEdge.Right, 900f, 0f, 100f, 100f, range, 4, 6))
    assertEquals(Span(2, 2, 1, 2), edgeResized(p, ResizeEdge.Left, 500f, 0f, 100f, 100f, range, 4, 6))
    // And the layout takes the new place and size, what it grows over stepping aside.
    val l = grid.place(app(1)).place(HomeItem.Widget(1, "p/q", 2, 2), 2, 2)
    val grown = l.resizeTo(widgetHomeId(1), 0, 0, 3, 2)
    assertEquals(Placed(HomeItem.Widget(1, "p/q", 2, 2), 0, 0, 3, 2), grown.find(widgetHomeId(1)))
    assertTrue(grown.find("pkg.1") != null)
  }

  @Test
  fun `Select makes one folder of the chosen icons, at the first one's place`() {
    val l = grid.place(app(1)).place(app(2)).place(app(3)).place(HomeItem.Widget(1, "p/q", 1, 1))
    val grouped = l.group(listOf("pkg.2", "pkg.1", "pkg.3", widgetHomeId(1)), "k")
    val folder = grouped.find(HomeItem.Folder("k").id)!!
    assertEquals(0 to 1, folder.row to folder.col)
    assertEquals(listOf("pkg.2", "pkg.1", "pkg.3"), (folder.item as HomeItem.Folder).apps.map { it.id })
    assertTrue(grouped.find(widgetHomeId(1)) != null)
    // One icon alone is not a folder.
    assertEquals(l, l.group(listOf("pkg.1"), "k"))
  }

  @Test
  fun `the dock shows unless the person hides it, and the look keeps that`() {
    assertTrue(HomeLook().dock)
    val hidden = grid.copy(look = HomeLook(dock = false))
    assertEquals(hidden, decodeLayout(encodeLayout(hidden), HomeSettings()))
  }

  @Test
  fun `a place in the dock is read from where the finger was let go`() {
    assertEquals(0, dockIndex(listOf(100f, 200f, 300f), 50f))
    assertEquals(2, dockIndex(listOf(100f, 200f, 300f), 250f))
    assertEquals(3, dockIndex(listOf(100f, 200f, 300f), 350f))
    assertEquals(0, dockIndex(emptyList(), 10f))
  }
}
