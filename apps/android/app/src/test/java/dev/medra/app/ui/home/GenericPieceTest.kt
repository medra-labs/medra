package dev.medra.app.ui.home

import dev.medra.app.settings.HomeSettings
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The generic pieces (an image first): they sit on the home like any piece and ride through the layout's rules for every kind. */
class GenericPieceTest {
  private val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true }
  private val image = HomeItem.Generic("image", "a1", mapOf("file" to "a1.jpg", "fit" to "fill"))
  private val grid = HomeLayout(columns = 4, rows = 6)

  @Test
  fun `a generic piece keeps its kind and values through the file`() {
    val back = codec.decodeFromString<HomeItem>(codec.encodeToString(HomeItem.serializer(), image))
    assertEquals(image, back)
    assertEquals("generic:image/a1", back.id)
  }

  @Test
  fun `two of a kind are two pieces, told apart by their key`() {
    assertTrue(HomeItem.Generic("image", "a").id != HomeItem.Generic("image", "b").id)
  }

  @Test
  fun `it is placed at its first size, can be resized and removed like a widget`() {
    val size = GenericPieces.size("image")
    val placed = grid.addItem(image, 0, size = size).layout
    assertEquals(Placed(image, 0, 0, size.first, size.second), placed.find(image.id))
    val bigger = placed.resize(image.id, 4, 3, HomeSettings()::sizes) { item, w, h -> HomeSettings().fitSize(item, w, h) }
    assertNotNull(bigger.find(image.id))
    assertTrue(image.resizable)
    assertTrue(bigger.remove(image.id).find(image.id) == null)
  }

  @Test
  fun `it survives the home being checked against what is installed`() {
    val l = grid.addItem(image, 0, size = 2 to 2).layout
    assertNotNull(reconcile(l, emptyList(), minis = emptyList(), widgets = emptySet()).find(image.id))
  }

  @Test
  fun `the fit is fill unless it says fit`() {
    assertEquals(androidx.compose.ui.layout.ContentScale.Crop, GenericPieces.fit(emptyMap()))
    assertEquals(androidx.compose.ui.layout.ContentScale.Crop, GenericPieces.fit(mapOf("fit" to "nonsense")))
    assertEquals(androidx.compose.ui.layout.ContentScale.Fit, GenericPieces.fit(mapOf("fit" to "fit")))
  }

  @Test
  fun `every kind the picker offers has a size, an icon and a name`() {
    for (kind in GenericPieces.kinds) {
      assertTrue(kind, GenericPieces.size(kind).let { it.first >= 1 && it.second >= 1 })
      assertTrue(kind, GenericPieces.icon(kind).isNotBlank())
    }
  }

  @Test
  fun `the ink is the colour a piece names, or the home's own`() {
    val home = androidx.compose.ui.graphics.Color.Red
    assertEquals(home, pieceInk(emptyMap(), home))
    assertEquals(home, pieceInk(mapOf("color" to "not a colour"), home))
    assertEquals(androidx.compose.ui.graphics.Color(0xFF112233), pieceInk(mapOf("color" to "#112233"), home))
  }

  @Test
  fun `the kinds are the picker's, each once`() {
    assertEquals(listOf("image", "clock", "text", "counter"), GenericPieces.kinds)
    assertEquals(GenericPieces.kinds.size, GenericPieces.kinds.toSet().size)
  }

  @Test
  fun `a piece with something to change offers Edit, one without does not`() {
    assertEquals(listOf(HoldAction.EditPiece), holdOf(HoldKind.Generic, HoldFacts(editable = true)).rows)
    assertEquals(emptyList<HoldAction>(), holdOf(HoldKind.Generic).rows)
    assertTrue(HoldKind.entries.filter { it != HoldKind.Generic }.none { HoldAction.EditPiece in holdOf(it, HoldFacts(editable = true)).rows })
  }

  @Test
  fun `changing a piece keeps the rest of its values and touches no other piece`() {
    val text = HomeItem.Generic("text", "t1", mapOf("text" to "old", "align" to "center"))
    val l = grid.addItem(text, 0, size = 4 to 1).layout.addItem(image, 0, size = 2 to 2).layout
    val after = l.updateGeneric(text.id, mapOf("text" to "new"))
    assertEquals(mapOf("text" to "new", "align" to "center"), (after.find(text.id)!!.item as HomeItem.Generic).values)
    assertEquals(l.find(image.id), after.find(image.id))
  }

  @Test
  fun `a counter goes up by one, never below zero, and starts at zero when its value is odd`() {
    assertEquals(0, GenericPieces.countOf(emptyMap()))
    assertEquals(0, GenericPieces.countOf(mapOf("count" to "abc")))
    assertEquals(0, GenericPieces.countOf(mapOf("count" to "-4")))
    assertEquals(mapOf("count" to "8"), GenericPieces.counted(mapOf("count" to "7")))
    val counter = HomeItem.Generic("counter", "k", mapOf("text" to "Water"))
    val placed = grid.addItem(counter, 0, size = GenericPieces.size("counter")).layout
    val next = placed.updateGeneric(counter.id, GenericPieces.counted(counter.values))
    assertEquals(mapOf("text" to "Water", "count" to "1"), (next.find(counter.id)!!.item as HomeItem.Generic).values)
  }
}
