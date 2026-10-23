package dev.medra.app.ui.chat

import dev.medra.app.contract.Piece
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.Held
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiScreen
import dev.medra.app.data.OpenUiSessions
import dev.medra.app.data.ReplySplit
import dev.medra.app.data.RetryCause
import dev.medra.app.data.Stale
import dev.medra.app.data.holdOnRetry
import dev.medra.app.data.whileHeld
import dev.openui.lang.Library
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A retry never wipes what the person sees (docs/DECISIONS.md, "A retry keeps the screen"): for every cause the server
 * gives, the answer shown stays, quietly marked as being fixed, and the new text takes its place piece by piece.
 */
class RetryHoldTest {
  private val library = Library.parse(File("../../../packages/library/generated/library.json").readText())

  private val first =
    """
    Así va tu día.

    ```openui-lang
    root = Reply([intro, water, glasses])
    intro = Text("Hoy")
    water = Row("Agua", null, "1,5 l", "hoy", "neutral", null, "glass-water")
    glasses = Progress("Vasos", 0.75)
    ```
    Sigue así.
    """.trimIndent()

  private fun screen(text: String): OpenUiScreen {
    val code = ReplySplit.of(text).code ?: return OpenUiScreen(null, emptyList())
    val s = OpenUiSessions.open(library, null) {}
    s.push(code)
    return OpenUiMapper.screen(s)
  }

  private fun shown(text: String): ChatTurn {
    val parts = ReplySplit.of(text)
    return ChatTurn("¿cómo voy?", before = parts.before, screen = screen(text), after = parts.after, text = text)
  }

  private fun children(screen: OpenUiScreen): List<Piece> = (screen.piece as Piece.Group).children

  @Test
  fun everyCauseKeepsWhatWasShown() {
    val turn = shown(first)
    for (cause in RetryCause.entries) {
      val after = turnAfter(turn, AssistantEvent.Retry(cause))
      val held = after.held
      assertEquals("$cause empties the text for the new one", "", after.text)
      assertEquals("$cause keeps the words before", turn.before, held?.before)
      assertEquals("$cause keeps the words after", turn.after, held?.after)
      assertEquals("$cause keeps every piece", children(turn.screen), children(held!!.screen))
      // The screen itself stays on the turn until the view model reads the new text over the hold.
      assertSame(turn.screen, after.screen)
    }
  }

  @Test
  fun aSecondRetryBeforeAnythingNewKeepsTheFirstHold() {
    for (cause in RetryCause.entries) {
      val once = turnAfter(shown(first), AssistantEvent.Retry(cause))
      val empty = once.copy(before = "", screen = OpenUiScreen(null, emptyList()), after = "")
      assertSame("$cause", once.held, holdOnRetry(cause, Held(), empty.held))
    }
  }

  @Test
  fun theNewTextTakesThePlaceOfTheHeldPiecesOneByOne() {
    val held = turnAfter(shown(first), AssistantEvent.Retry(RetryCause.Faults)).held!!
    val second = first.replace("Text(\"Hoy\")", "Text(\"Hoy, martes\")").replace("0.75", "0.8")
    // Nothing of the new text yet: all of it is held.
    var now = whileHeld(held, "", OpenUiScreen(null, emptyList()), "", screenStarted = false)
    assertEquals(held.before, now.before)
    assertEquals(Stale(before = true, pieces = setOf(0, 1, 2), after = true), now.stale)
    // The words and the first two pieces have come: the third is still the held one.
    val upTo = second.substringBefore("glasses = ")
    now = whileHeld(held, ReplySplit.of(upTo).before, screen(upTo), "", screenStarted = true)
    assertEquals("Así va tu día.", now.before.trim())
    assertEquals(setOf(2), now.stale.pieces)
    assertEquals(3, children(now.screen).size)
    assertTrue(now.stale.after)
    // All of it has come: nothing is held.
    val parts = ReplySplit.of(second)
    now = whileHeld(held, parts.before, screen(second), parts.after, screenStarted = true)
    assertEquals(Stale(), now.stale)
    assertEquals(children(screen(second)), children(now.screen))
  }

  @Test
  fun theWholeAnswerEndsTheHold() {
    val held = turnAfter(shown(first), AssistantEvent.Retry(RetryCause.Steer))
    val done = turnAfter(held, AssistantEvent.Done(first))
    assertNull(done.held)
    assertEquals(Stale(), done.stale)
  }
}
