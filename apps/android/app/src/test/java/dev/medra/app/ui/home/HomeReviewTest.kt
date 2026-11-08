package dev.medra.app.ui.home

import dev.medra.app.settings.HomeReviewSettings
import dev.medra.app.settings.HomeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The review only advises: it names what it sees and never changes the layout. */
class HomeReviewTest {
  private fun piece(key: String) = HomeItem.Generic("text", key, mapOf("text" to key))
  private fun layout(vararg items: Placed, extra: List<HomePage> = emptyList()) = HomeLayout(columns = 4, rows = 6, pages = listOf(HomePage(items.toList())) + extra)

  @Test
  fun `a home with room and few pieces has nothing to say`() {
    assertTrue(reviewHome(layout(Placed(piece("a"), 0, 0, 4, 1), Placed(piece("b"), 2, 0, 2, 2))).isEmpty())
  }

  @Test
  fun `pieces on top of each other are noticed with both ids`() {
    val notes = reviewHome(layout(Placed(piece("a"), 0, 0, 2, 2), Placed(piece("b"), 1, 1, 2, 2)))
    assertEquals(listOf(HomeNote(HomeNoteKind.Overlap, 0, listOf(piece("a").id, piece("b").id))), notes)
  }

  @Test
  fun `a piece outside the grid is noticed`() {
    val notes = reviewHome(layout(Placed(piece("a"), 5, 3, 2, 2)))
    assertEquals(listOf(HomeNoteKind.OutOfGrid), notes.map { it.kind })
  }

  @Test
  fun `too many pieces and a nearly full page are told apart, by the settings`() {
    val seven = layout(*(0 until 7).map { Placed(piece("p$it"), it % 6, if (it < 6) 0 else 1, 1, 1) }.toTypedArray())
    assertEquals(listOf(HomeNoteKind.TooManyPieces), reviewHome(seven).map { it.kind })
    assertTrue(reviewHome(seven, HomeSettings(review = HomeReviewSettings(maxPiecesPerPage = 9))).isEmpty())
    val full = layout(Placed(piece("a"), 0, 0, 4, 6))
    assertEquals(listOf(HomeNoteKind.Crowded), reviewHome(full).map { it.kind })
    assertTrue(reviewHome(full, HomeSettings(review = HomeReviewSettings(maxFill = 0.95))).isEmpty())
  }

  @Test
  fun `an empty page is noticed unless the person turned that off`() {
    val l = layout(Placed(piece("a"), 0, 0), extra = listOf(HomePage()))
    assertEquals(listOf(HomeNote(HomeNoteKind.EmptyPage, 1)), reviewHome(l))
    assertTrue(reviewHome(l, HomeSettings(review = HomeReviewSettings(warnEmptyPages = false))).isEmpty())
  }

  @Test
  fun `reviewing changes nothing`() {
    val l = layout(Placed(piece("a"), 0, 0, 2, 2), Placed(piece("b"), 1, 1, 2, 2))
    val before = l.copy()
    reviewHome(l)
    assertEquals(before, l)
  }
}
