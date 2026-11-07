package dev.medra.app.ui.home

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Groups of pieces: made by dropping one piece on another, emptied one by one until a single piece is left. */
class GroupPieceTest {
  private val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true }
  private val a = HomeItem.Generic("text", "a", mapOf("text" to "one"))
  private val b = HomeItem.Generic("clock", "b")
  private val c = HomeItem.Generic("text", "c", mapOf("text" to "three"))
  private val start = HomeLayout(columns = 4, rows = 6)
    .addItem(a, 0, at = 0 to 0, size = 2 to 1).layout
    .addItem(b, 0, at = 2 to 0, size = 2 to 1).layout
    .addItem(c, 0, at = 4 to 0, size = 2 to 1).layout

  @Test
  fun `a group keeps its pieces through the file`() {
    val group = HomeItem.Group("g", listOf(a, b), current = 1)
    assertEquals(group, codec.decodeFromString<HomeItem>(codec.encodeToString(HomeItem.serializer(), group)))
    assertEquals("group:g", group.id)
  }

  @Test
  fun `dropping a piece on another makes a group at the place of the one dropped on`() {
    assertTrue(canMerge(a, b))
    val merged = start.merge(a.id, b.id, "g1")
    val group = merged.find("group:g1")!!
    assertEquals(listOf(b, a), (group.item as HomeItem.Group).pieces)
    assertEquals(2 to 0, group.row to group.col)
    assertNull(merged.find(a.id))
  }

  @Test
  fun `a piece dropped on a group goes in it, and a group dropped on one brings its pieces`() {
    val one = start.merge(a.id, b.id, "g1").merge(c.id, "group:g1", "g2")
    assertEquals(listOf(b, a, c), (one.find("group:g1")!!.item as HomeItem.Group).pieces)
    val two = start.merge(a.id, b.id, "g1").merge("group:g1", c.id, "g2")
    assertEquals(listOf(c, b, a), (two.find("group:g2")!!.item as HomeItem.Group).pieces)
  }

  @Test
  fun `widgets and icons do not go in a group`() {
    assertFalse(canMerge(HomeItem.Widget(1, "p/q"), a))
    assertFalse(canMerge(a, HomeItem.App("x.y")))
    assertFalse(canMerge(a, a))
  }

  @Test
  fun `taking pieces out leaves the last one as itself`() {
    val grouped = start.merge(a.id, b.id, "g1").merge(c.id, "group:g1", "g2")
    val out = grouped.takeOutOfGroup("group:g1", a.id)
    assertEquals(listOf(b, c), (out.find("group:g1")!!.item as HomeItem.Group).pieces)
    assertTrue(out.find(a.id) != null)
    val last = out.remove(c.id)
    assertEquals(b, last.find(b.id)!!.item)
    assertNull(last.find("group:g1"))
  }

  @Test
  fun `showing a piece is kept inside the range, and every piece in a group counts as on the home`() {
    val grouped = start.merge(a.id, b.id, "g1")
    assertEquals(1, (grouped.showInGroup("group:g1", 9).find("group:g1")!!.item as HomeItem.Group).current)
    assertTrue(grouped.allItems().containsAll(listOf(a, b)))
    assertTrue(grouped.pageOf(a.id) == 0)
  }

  @Test
  fun `checking the home keeps a group whole`() {
    val grouped = start.merge(a.id, b.id, "g1")
    assertEquals(grouped.find("group:g1"), reconcile(grouped, emptyList()).find("group:g1"))
  }
}
