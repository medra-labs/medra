package dev.medra.app.ui.chat

import dev.medra.app.data.Piece
import dev.medra.app.data.SampleConversations
import dev.medra.app.data.SampleThreads
import dev.medra.app.data.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SampleThreadsTest {
  @Test
  fun theFilmsThreadBelongsToAConversationInTheList() {
    val titles = SampleConversations().conversations.map { it.title }
    assertTrue("Training and a haircut" in titles && SampleThreads.has("Training and a haircut"))
  }

  @Test
  fun theFilmsAnswerHasABannerAndFourPosters() {
    val answer = SampleThreads.byTitle("Training and a haircut")!!.turns.filterIsInstance<Turn.Agent>().single()
    assertTrue(answer.pieces[0] is Piece.Photo)
    assertEquals(4, (answer.pieces[1] as Piece.Posters).items.size)
  }

  @Test
  fun unknownTitlesHaveNoThread() {
    assertNull(SampleThreads.byTitle("Nothing"))
  }
}
