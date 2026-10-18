package dev.medra.app.ui.home

import dev.medra.app.data.MedraApp
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Widgets on the paged home: where they fit, what they push on, and when they leave. */
class HomeWidgetPlacementTest {
  private fun app(n: Int) = HomeItem.App("pkg.$n")
  private fun widget(id: Int, columns: Int = 4, rows: Int = 1, app: String? = null) = HomeItem.Widget(id, "dev.medra.app/.widgets.AskWidgetReceiver", columns, rows, app)

  /** The real grid: 4 columns by 5 rows. */
  private val capacity = 20

  @Test
  fun `apps fill a page place by place, as before widgets`() {
    val cells = pack((1..6).map(::app), 4, 5)
    assertEquals(Cell(0, 0), cells[0])
    assertEquals(Cell(0, 3), cells[3])
    assertEquals(Cell(1, 1), cells[5])
  }

  @Test
  fun `a wide widget starts a row of its own and the apps after it go under it`() {
    val cells = pack(listOf(app(1), widget(7), app(2)), 4, 5)
    assertEquals(Cell(0, 0), cells[0])
    assertEquals(Cell(1, 0, 4, 1), cells[1])
    assertEquals(Cell(2, 0), cells[2])
  }

  @Test
  fun `apps after a small widget fill the places beside it, in order`() {
    val cells = pack(listOf(widget(7, 2, 2), app(1), app(2), app(3), app(4), app(5)), 4, 5)
    assertEquals(Cell(0, 0, 2, 2), cells[0])
    assertEquals(listOf(Cell(0, 2), Cell(0, 3), Cell(1, 2), Cell(1, 3), Cell(2, 0)), cells.drop(1))
  }

  @Test
  fun `a widget never takes more places than the grid has`() {
    assertEquals(Cell(0, 0, 4, 5), pack(listOf(widget(7, 9, 9)), 4, 5)[0])
  }

  @Test
  fun `what does not fit on a page goes to the next one, in order`() {
    // 16 apps take four rows; a 4 by 2 widget needs two more and there is one, so it and what follows move on.
    val l = HomeLayout(pages = listOf((1..16).map(::app) + widget(7, 4, 2) + app(17))).normalized(capacity)
    assertEquals(16, l.pages[0].size)
    assertEquals(listOf("widget:7", "pkg.17"), l.pages[1].map { it.id })
  }

  @Test
  fun `a page with only apps still holds its capacity, whatever the columns`() {
    assertEquals(2, fitting((1..5).map(::app), 2, 4))
    assertEquals(20, fitting((1..25).map(::app), 20, 4))
  }

  @Test
  fun `a widget goes on the last page that has room for it, or a new page`() {
    val full = HomeLayout(pages = listOf((1..18).map(::app)))
    // Two places are left, not a row: a 4 by 1 widget starts a new page.
    assertEquals(2, full.addWidget(widget(7), capacity).pages.size)
    val roomy = HomeLayout(pages = listOf((1..8).map(::app)))
    assertEquals(listOf(9), roomy.addWidget(widget(7), capacity).pages.map { it.size })
  }

  @Test
  fun `the finger's place counts the items that start before it`() {
    val cells = pack(listOf(widget(7, 4, 1), app(1), app(2)), 4, 5).filterNotNull()
    // Under the widget, the second place of the second row is after the widget and the first app.
    assertEquals(2, indexAt(cells, 1, 1, 4))
    assertEquals(0, indexAt(cells, 0, 0, 4))
    // With apps only it is the place's own number.
    assertEquals(5, indexAt(pack((1..8).map(::app), 4, 5).filterNotNull(), 1, 1, 4))
  }

  @Test
  fun `a widget the system forgot, or of an app that was deleted, leaves the home`() {
    val l = HomeLayout(pages = listOf(listOf(widget(1), widget(2, 2, 2, app = "agua"), widget(3, 2, 2, app = "pasos"))))
    val agua = MedraApp("agua", "Agua", "notebook-text", "tracker", "Tracker")
    val out = reconcile(l, emptyList(), capacity, minis = listOf(agua), widgets = setOf(2, 3))
    assertEquals(listOf("widget:2"), out.pages.flatten().map { it.id })
    // Without word from the system or the backend, nothing leaves.
    assertEquals(3, reconcile(l, emptyList(), capacity).widgets().size)
  }

  @Test
  fun `a widget moves like an app, stays out of the dock, and its id is given back when it leaves`() {
    val l = HomeLayout(pages = listOf(listOf(app(1), widget(7), app(2))))
    assertEquals(l, l.toDock("widget:7", 4, capacity))
    val earlier = l.shift("widget:7", -1, capacity)
    assertEquals(listOf("widget:7", "pkg.1", "pkg.2"), earlier.pages[0].map { it.id })
    val removed = l.removeFromHome("widget:7", capacity)
    assertEquals(listOf(7), l.widgetsGoneIn(removed).map { it.widgetId })
    assertTrue(removed.widgetsGoneIn(removed).isEmpty())
  }

  @Test
  fun `a widget is kept and read back with the rest of the home`() {
    val dir = Files.createTempDirectory("home").toFile()
    val store = JsonHomeStore(File(dir, "layout.json"))
    val l = HomeLayout(pages = listOf(listOf(app(1), widget(7, 2, 2, app = "agua"))), columns = 4)
    store.save(l)
    assertEquals(l, store.load())
    assertTrue(File(dir, "layout.json").readText().contains("\"widget\""))
    dir.deleteRecursively()
  }

  @Test
  fun `an item past the end of a full page has no place`() {
    assertNull(pack((1..5).map(::app), 2, 2)[4])
  }
}
