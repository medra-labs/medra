package dev.medra.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class RowPreviewTest {
  @Test
  fun aRowShowsTheAnswersFirstWords() {
    assertEquals("Tres sitios para empezar.", rowPreview("Tres sitios para empezar.\nAlfama y Belém."))
    assertEquals("Antes.", rowPreview("Antes.\n```openui\nroot = Reply([])\n```\nDespués."))
  }

  @Test
  fun anAnswerThatIsOnlyAScreenLeavesNoMarkInTheRow() {
    // A question card or a plan with no words: the row says who answered and nothing stands in for the words (was "·").
    assertEquals("", rowPreview("```openui\nroot = Reply([ask])\n```"))
    assertEquals("", rowPreview(""))
  }
}
