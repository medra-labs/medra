package dev.medra.app.ui.home

import dev.medra.app.data.MedraApp
import dev.medra.app.settings.HomeSettings
import dev.medra.app.settings.ItemSize
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The free grid: placing, moving with what is in the way stepping aside, resizing, folders, stacks, and the migration. */
class HomeGridTest {
  private fun app(n: Int) = HomeItem.App("pkg.$n")
  private fun widget(id: Int, columns: Int = 2, rows: Int = 2, app: String? = null) = HomeItem.Widget(id, "dev.medra.app/dev.medra.app.widgets.AskWidgetReceiver", columns, rows, app)
  private val grid = HomeLayout(columns = 4, rows = 6)

  private fun HomeLayout.at(id: String): Triple<Int, Int, Int>? = find(id)?.let { Triple(pageOf(id), it.row, it.col) }

  @Test
  fun `an item takes the first free cell with room for it, on the first page that has one`() {
    var l = grid.place(app(1)).place(app(2))
    assertEquals(Triple(0, 0, 0), l.at("pkg.1"))
    assertEquals(Triple(0, 0, 1), l.at("pkg.2"))
    // A 4 by 2 widget goes under the apps, where a whole row is free.
    l = l.place(widget(7), 4, 2)
    assertEquals(Placed(widget(7), 1, 0, 4, 2), l.find(widgetHomeId(7)))
    // An item bigger than any free place starts a new page.
    l = l.place(widget(8), 4, 4).place(widget(9), 4, 4)
    assertEquals(1, l.pageOf(widgetHomeId(8)))
    assertEquals(2, l.pageOf(widgetHomeId(9)))
  }

  @Test
  fun `empty cells stay empty, with no pull toward the top`() {
    val l = grid.place(app(1)).moveTo("pkg.1", 0, 5, 3)
    assertEquals(Placed(app(1), 5, 3), l.find("pkg.1"))
    assertTrue(l.fits(l.pages[0], 0, 0, 4, 5))
  }

  @Test
  fun `a move onto an item makes it step aside to the nearest free cell`() {
    val l = grid.place(app(1)).place(app(2)).place(app(3))
    val moved = l.moveTo("pkg.3", 0, 0, 0)
    assertEquals(Triple(0, 0, 0), moved.at("pkg.3"))
    // pkg.1 was at (0,0): it goes to the free cell nearest to it, (0,2), and pkg.2 stays.
    assertEquals(Triple(0, 0, 1), moved.at("pkg.2"))
    assertEquals(Triple(0, 0, 2), moved.at("pkg.1"))
  }

  @Test
  fun `a move with no room for what is in the way changes nothing`() {
    val l = HomeLayout(columns = 2, rows = 1).place(app(1)).place(app(2)).place(widget(5), 2, 1)
    // A 2 by 1 widget on a full page of two apps: they cannot both step aside.
    assertEquals(l, l.moveTo(widgetHomeId(5), 0, 0, 0))
  }

  @Test
  fun `a move is kept inside the grid and can start a new page past the last`() {
    val l = grid.place(widget(1), 4, 2)
    assertEquals(Placed(widget(1), 4, 0, 4, 2), l.moveTo(widgetHomeId(1), 0, 9, 3).find(widgetHomeId(1)))
    val apps = grid.place(app(1)).place(app(2))
    val next = apps.moveTo("pkg.2", 1, 2, 2)
    assertEquals(2, next.pages.size)
    assertEquals(Triple(1, 2, 2), next.at("pkg.2"))
    // The page it left is dropped once empty, unless a drag is still going on.
    val alone = grid.place(app(1))
    assertEquals(1, alone.copy(pages = alone.pages + HomePage()).moveTo("pkg.1", 1, 0, 0).pages.size)
    assertEquals(2, alone.copy(pages = alone.pages + HomePage()).moveTo("pkg.1", 1, 0, 0, keepEmpty = true).pages.size)
  }

  @Test
  fun `resizing grows in place, pushes what it covers aside, and keeps to its sizes`() {
    val l = grid.place(widget(1), 2, 2).place(app(1))
    assertEquals(Triple(0, 0, 2), l.at("pkg.1"))
    val wide = l.resize(widgetHomeId(1), 4, 2)
    assertEquals(Placed(widget(1), 0, 0, 4, 2), wide.find(widgetHomeId(1)))
    assertEquals(Triple(0, 2, 0), wide.at("pkg.1"))
    // The widget's own range is the limit, and so is the grid.
    val sizes = { _: HomeItem -> ItemSize(2, 2, 4, 4) }
    assertEquals(Placed(widget(1), 0, 0, 2, 2), l.resize(widgetHomeId(1), 1, 1, sizes).find(widgetHomeId(1)))
    assertEquals(4, l.resize(widgetHomeId(1), 9, 9, sizes).find(widgetHomeId(1))!!.height)
    // An app is not resized.
    assertEquals(l, l.resize("pkg.1", 2, 2))
  }

  @Test
  fun `a widget grown at the right edge shifts left to stay inside`() {
    val l = grid.place(widget(1), 2, 2).moveTo(widgetHomeId(1), 0, 0, 2)
    assertEquals(Placed(widget(1), 0, 0, 4, 2), l.resize(widgetHomeId(1), 4, 2).find(widgetHomeId(1)))
  }

  @Test
  fun `an app dropped on an app makes a folder where the second was, and more apps go in it`() {
    val l = grid.place(app(1)).place(app(2)).place(app(3))
    val folder = l.merge("pkg.2", "pkg.1", "k")
    val f = folder.find("folder:k")!!
    assertEquals(0 to 0, f.row to f.col)
    assertEquals(listOf(app(1), app(2)), (f.item as HomeItem.Folder).apps)
    assertNull(folder.find("pkg.2"))
    assertTrue("pkg.2" in folder.placed())
    val three = folder.merge("pkg.3", "folder:k", "x")
    assertEquals(3, (three.find("folder:k")!!.item as HomeItem.Folder).apps.size)
    // A widget does not go into a folder.
    assertFalse(canMerge(widget(4), app(1)))
  }

  @Test
  fun `a folder gives an app back to the home and is that app again when one is left`() {
    val l = grid.place(app(1)).place(app(2)).merge("pkg.2", "pkg.1", "k").renameFolder("folder:k", "Work")
    assertEquals("Work", (l.find("folder:k")!!.item as HomeItem.Folder).name)
    val out = l.takeOutOfFolder("folder:k", "pkg.2")
    assertEquals(Placed(app(1), 0, 0), out.find("pkg.1"))
    assertNotNull(out.find("pkg.2"))
    assertNull(out.find("folder:k"))
    // Removing the folder takes its apps off the home with it.
    assertTrue(l.remove("folder:k").pages.isEmpty())
  }

  @Test
  fun `a widget dropped on a widget makes a stack, which shows one at a time and rotates by the hour`() {
    val l = grid.place(widget(1), 2, 2).place(widget(2), 2, 2).place(widget(3), 4, 2)
    val stack = l.merge(widgetHomeId(2), widgetHomeId(1), "s")
    val s = stack.find("stack:s")!!
    assertEquals(Placed(HomeItem.Stack("s", listOf(widget(1), widget(2))), 0, 0, 2, 2), s)
    val three = stack.merge(widgetHomeId(3), "stack:s", "z")
    val st = three.find("stack:s")!!.item as HomeItem.Stack
    assertEquals(3, st.widgets.size)
    assertEquals(2, (three.showInStack("stack:s", 2).find("stack:s")!!.item as HomeItem.Stack).current)
    // Rotating, the day is split evenly between them: three widgets, eight hours each.
    val rotating = (three.setRotate("stack:s", true).find("stack:s")!!.item as HomeItem.Stack)
    assertEquals(0, rotating.shown(7))
    assertEquals(1, rotating.shown(8))
    assertEquals(2, rotating.shown(23))
    assertEquals(0, rotationIndex(0, 12))
  }

  @Test
  fun `a stack lets a widget out, is that widget again with one left, and gives ids back when it goes`() {
    val l = grid.place(widget(1), 2, 2).place(widget(2), 2, 2).merge(widgetHomeId(2), widgetHomeId(1), "s")
    val out = l.takeOutOfStack("stack:s", widgetHomeId(2))
    assertEquals(Placed(widget(1), 0, 0, 2, 2), out.find(widgetHomeId(1)))
    assertNotNull(out.find(widgetHomeId(2)))
    assertEquals(listOf(1, 2), l.widgetsGoneIn(l.remove("stack:s")).map { it.widgetId })
    assertEquals(listOf(2), l.widgetsGoneIn(l.remove(widgetHomeId(2))).map { it.widgetId })
  }

  @Test
  fun `a widget the system forgot, or of an app that was deleted, leaves the home and its stack`() {
    val mini = MedraApp("agua", "Agua", "droplet", "tracker", "Tracker")
    val l = grid.place(widget(1), 2, 2).place(widget(2, app = "agua"), 2, 2).place(widget(3), 2, 2).merge(widgetHomeId(3), widgetHomeId(1), "s")
    val after = reconcile(l, emptyList(), minis = emptyList(), widgets = setOf(1, 2))
    // Widget 3 is gone, so the stack is widget 1 again; widget 2 shows an app that was deleted.
    assertEquals(listOf(1), after.widgets().map { it.widgetId })
    assertEquals(Placed(widget(1), 0, 0, 2, 2), after.find(widgetHomeId(1)))
    assertEquals(2, reconcile(l, emptyList(), minis = listOf(mini), widgets = setOf(1, 2)).widgets().size)
  }

  @Test
  fun `a block is put back once, at its size, and resized in its range`() {
    val settings = HomeSettings()
    val l = grid.addBlock(BlockKind.Agents, 4 to 1)
    assertEquals(l, l.addBlock(BlockKind.Agents, 4 to 1))
    assertEquals(setOf(BlockKind.Agents), l.blocks())
    val id = blockHomeId(BlockKind.Agents)
    assertEquals(2, l.resize(id, 4, 9, settings::sizes).find(id)!!.height)
    assertEquals(2, l.resize(id, 1, 1, settings::sizes).find(id)!!.width)
  }

  @Test
  fun `TalkBack's nudges move a cell at a time and cross pages at the sides`() {
    val l = grid.place(app(1)).place(app(2))
    assertEquals(Triple(0, 1, 0), l.nudge("pkg.1", 1, 0).at("pkg.1"))
    assertEquals(l, l.nudge("pkg.1", -1, 0))
    assertEquals(Triple(1, 0, 0), l.moveTo("pkg.2", 0, 0, 3).nudge("pkg.2", 0, 1).at("pkg.2"))
  }

  @Test
  fun `a smaller grid places again only what no longer fits`() {
    val l = grid.place(app(1)).moveTo("pkg.1", 0, 5, 3).place(app(2))
    val small = l.fitGrid(4, 5)
    assertEquals(Triple(0, 0, 0), small.at("pkg.2"))
    assertEquals(Triple(0, 4, 3), small.at("pkg.1"))
    assertEquals(l, l.fitGrid(4, 6))
  }

  @Test
  fun `the finger is turned into cells, for a drag and for a handle`() {
    assertEquals(2 to 3, cellAt(350f, 250f, 400f, 600f, 4, 6))
    // Held 10 px into an icon of 100 px cells, the finger at 215 puts its top left over cell 2.
    assertEquals(0 to 2, dropCell(215f, 40f, 10f, 10f, 100f, 100f, 1, 1, 4, 6))
    // A 4 wide widget cannot start past the first column.
    assertEquals(0 to 0, dropCell(390f, 0f, 0f, 0f, 100f, 100f, 4, 2, 4, 6))
    assertEquals(3 to 2, resizedSpan(2, 2, 120f, -40f, 100f, 100f))
    assertEquals(1 to 1, resizedSpan(1, 1, -300f, -300f, 100f, 100f))
  }

  @Test
  fun `the first version's layout is brought over with nothing lost`() {
    val settings = HomeSettings()
    val old = """{"pages":[[{"type":"app","packageName":"a"},{"type":"widget","widgetId":4,"provider":"p/q","columns":4,"rows":1},{"type":"app","packageName":"b"},{"type":"medra-app","app":"agua","name":"Agua","icon":"droplet"}],[{"type":"app","packageName":"c"}]],"dock":["d"],"known":["a","b","c","d"],"columns":4}"""
    val l = decodeLayout(old, settings)!!
    // Brought over with its blocks, which become widgets once the server says which (movedToWidgets).
    assertEquals(BLOCKS_VERSION, l.version)
    assertEquals(listOf("d"), l.dock)
    assertEquals(setOf("a", "b", "c", "d"), l.known)
    // Today's pieces become the first page of blocks.
    assertTrue(l.pages[0].items.all { it.item is HomeItem.Block })
    // Each old page keeps its order, row by row: the app, the widget's row under it, then the next app and the Medra app.
    assertEquals(Placed(HomeItem.App("a"), 0, 0), l.find("a"))
    assertEquals(Placed(HomeItem.Widget(4, "p/q", 4, 1), 1, 0, 4, 1), l.find(widgetHomeId(4)))
    assertEquals(Placed(HomeItem.App("b"), 0, 1), l.find("b"))
    assertEquals(1, l.pageOf(miniHomeId("agua")))
    assertEquals(2, l.pageOf("c"))
  }

  @Test
  fun `the first version's file is read, kept beside the new one, and written in the new shape`() {
    val dir = Files.createTempDirectory("home").toFile()
    val file = File(dir, "layout.json").also { it.writeText("""{"pages":[[{"type":"app","packageName":"a"}]],"dock":[],"known":["a"]}""") }
    val store = JsonHomeStore(file)
    val l = store.load()!!
    assertEquals(Placed(HomeItem.App("a"), 0, 0), l.find("a"))
    assertTrue(File(dir, "layout.v1.json").exists())
    store.save(l)
    assertTrue(file.readText().contains("\"version\": 2"))
    assertEquals(l, store.load())
    dir.deleteRecursively()
  }
}
