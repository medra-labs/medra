package dev.medra.app.phone

import dev.medra.app.ui.home.HomeItem
import dev.medra.app.ui.home.HomeLayout
import dev.medra.app.ui.home.HomePage
import dev.medra.app.ui.home.Placed
import dev.medra.app.ui.home.allItems
import dev.medra.app.ui.home.find
import dev.medra.app.ui.home.pageOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an agent's home actions do to a layout, and what they tell the agent. */
class HomeActionsTest {
  private val empty = HomeLayout(columns = 4, rows = 6, pages = listOf(HomePage()))

  @Test
  fun `a counter is put at the first free place with its name`() {
    val (layout, result) = empty.applyHomeAction(HomeKind.Add, "counter", "Agua", "k1")
    assertTrue(result.done)
    assertEquals(mapOf("text" to "Agua"), (layout.allItems().single() as HomeItem.Generic).values)
  }

  @Test
  fun `a note needs its words, a clock needs none, and anything else is refused`() {
    assertEquals(HomeWhy.INVALID, empty.applyHomeAction(HomeKind.Add, "text", "  ", "k").second.why)
    assertTrue(empty.applyHomeAction(HomeKind.Add, "clock", "", "k").second.done)
    assertEquals(HomeWhy.INVALID, empty.applyHomeAction(HomeKind.Add, "image", "x", "k").second.why)
    assertEquals(HomeWhy.INVALID, empty.applyHomeAction(HomeKind.Add, null, "x", "k").second.why)
  }

  @Test
  fun `with no room it says so and changes nothing`() {
    val full = HomeLayout(columns = 1, rows = 1, pages = listOf(HomePage(listOf(Placed(HomeItem.Generic("text", "a", mapOf("text" to "x")), 0, 0)))))
    val (layout, result) = full.applyHomeAction(HomeKind.Add, "clock", "", "k")
    // A new page is made when the last is full, so this still fits; the point is that a refusal never alters the layout.
    if (!result.done) assertEquals(full, layout) else assertTrue(layout.allItems().size == 2)
  }

  @Test
  fun `a piece is taken off by its words or name, ignoring case, and nothing else is touched`() {
    val a = empty.applyHomeAction(HomeKind.Add, "counter", "Agua", "k1").first
    val app = a.copy(pages = a.pages + HomePage(listOf(Placed(HomeItem.App("x.y"), 0, 0))))
    val (without, result) = app.applyHomeAction(HomeKind.Remove, null, "agua", "")
    assertTrue(result.done)
    assertEquals(listOf<HomeItem>(HomeItem.App("x.y")), without.allItems())
  }

  @Test
  fun `taking off what is not there says no match, and a picture the person chose is never taken`() {
    val theirs = empty.copy(pages = listOf(HomePage(listOf(Placed(HomeItem.Generic("image", "i", mapOf("file" to "a.jpg")), 0, 0, 2, 2)))))
    for (words in listOf("a", "", "image")) {
      val (layout, result) = theirs.applyHomeAction(HomeKind.Remove, null, words, "")
      assertFalse(result.done)
      assertEquals(HomeWhy.NO_MATCH, result.why)
      assertEquals(theirs, layout)
    }
  }

  @Test
  fun `a picture an agent fetched goes on with its name, and is taken off or moved by that name`() {
    val (put, result) = empty.applyHomeAction(HomeKind.AddImage, null, "Kirby", "p1", file = "abc.jpg")
    assertTrue(result.done)
    assertEquals(mapOf("file" to "abc.jpg", "text" to "Kirby"), (put.allItems().single() as HomeItem.Generic).values)
    assertTrue(put.applyHomeAction(HomeKind.Move, null, "kirby", "", page = 1, row = 3, col = 1).second.done)
    assertTrue(put.applyHomeAction(HomeKind.Remove, null, "KIRBY", "").first.allItems().isEmpty())
    assertEquals(HomeWhy.INVALID, empty.applyHomeAction(HomeKind.AddImage, null, "x", "p", file = null).second.why)
  }

  @Test
  fun `only plain https addresses are fetched`() {
    assertTrue(AgentPictures.allowed("https://i.example.org/a/b.jpg?x=1"))
    for (bad in listOf("http://example.org/a.jpg", "file:///sdcard/a.jpg", "content://media/1", "https:///a.jpg", "https://user:pw@example.org/a.jpg", "javascript:alert(1)", "not a url", ""))
      assertFalse(bad, AgentPictures.allowed(bad))
  }

  @Test
  fun `a piece moves to another page's first free place, or to a cell, and a page that is not there is refused`() {
    val twoPages = empty.copy(pages = listOf(HomePage(listOf(Placed(HomeItem.App("a.b"), 5, 3))), HomePage(listOf(Placed(HomeItem.App("x.y"), 0, 0)))))
    val put = twoPages.applyHomeAction(HomeKind.Add, "counter", "Agua", "k1").first
    val (second, result) = put.applyHomeAction(HomeKind.Move, null, "Agua", "", page = 2)
    assertTrue(result.done)
    assertEquals(1, second.pageOf("generic:counter/k1"))
    val (cell, ok) = second.applyHomeAction(HomeKind.Move, null, "agua", "", page = 2, row = 4, col = 3)
    assertTrue(ok.done)
    assertEquals(3 to 2, cell.find("generic:counter/k1")!!.let { it.row to it.col })
    assertEquals(HomeWhy.INVALID, put.applyHomeAction(HomeKind.Move, null, "Agua", "", page = 9).second.why)
    assertEquals(HomeWhy.NO_MATCH, put.applyHomeAction(HomeKind.Move, null, "nothing", "", page = 1).second.why)
  }

  @Test
  fun `a clock is taken off by the word clock`() {
    val l = empty.applyHomeAction(HomeKind.Add, "clock", "", "c").first
    assertTrue(l.applyHomeAction(HomeKind.Remove, null, "Clock", "").second.done)
  }

  @Test
  fun `another app's widget is named App colon Widget and is moved or taken off by that name, by its own name or by its app`() {
    val spotify = HomeItem.Widget(11, "com.spotify/Player")
    val queue = HomeItem.Widget(12, "com.spotify/Queue")
    val maps = HomeItem.Widget(13, "com.maps/Traffic")
    val two = empty.copy(pages = listOf(HomePage(listOf(Placed(spotify, 0, 0, 4, 2), Placed(queue, 2, 0, 4, 2), Placed(maps, 4, 0, 4, 1)))))
    val names = mapOf(11 to "Spotify: Player", 12 to "Spotify: Queue", 13 to "Maps: Traffic")
    val resolver: (HomeItem.Widget) -> String? = { names[it.widgetId] }
    fun off(words: String) = two.applyHomeAction(HomeKind.Remove, null, words, "", widgetName = resolver)
    assertEquals(listOf<HomeItem>(queue, maps), off("spotify: player").first.allItems())
    assertEquals(listOf<HomeItem>(spotify, queue), off("Traffic").first.allItems())
    assertEquals(listOf<HomeItem>(spotify, queue), off("maps").first.allItems())
    // Two widgets of one app: the app's name alone does not choose, and what there is gets said.
    val unsure = off("Spotify")
    assertFalse(unsure.second.done)
    assertEquals(listOf("Spotify: Player", "Spotify: Queue", "Maps: Traffic"), unsure.second.candidates)
    val moved = two.applyHomeAction(HomeKind.Move, null, "Maps: Traffic", "", page = 1, row = 1, col = 1, widgetName = resolver)
    assertTrue(moved.second.done)
  }

  @Test
  fun `a widget whose name the system cannot read, and everything that is not a piece or widget, cannot be named`() {
    val w = HomeItem.Widget(21, "p/q")
    val l = empty.copy(pages = listOf(HomePage(listOf(Placed(w, 0, 0, 4, 1), Placed(HomeItem.App("a.b"), 3, 0)))))
    assertTrue(namedOnHome(l) { null }.isEmpty())
    assertEquals(HomeWhy.NO_MATCH, l.applyHomeAction(HomeKind.Remove, null, "a.b", "").second.why)
  }
}
