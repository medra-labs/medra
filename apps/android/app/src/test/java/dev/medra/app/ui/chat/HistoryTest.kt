package dev.medra.app.ui.chat

import dev.medra.app.data.Turn
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryTest {
  @Test
  fun answeredExchangesAreSentAsPairs() {
    val turns = listOf(ChatTurn("hi", text = "hello", working = false), ChatTurn("and?", text = "more", working = false))
    assertEquals(listOf(Turn("user", "hi"), Turn("assistant", "hello"), Turn("user", "and?"), Turn("assistant", "more")), historyOf(turns))
  }

  @Test
  fun anExchangeThatFailedIsLeftOut() {
    val turns = listOf(ChatTurn("hi", failure = "x", working = false), ChatTurn("again", text = "ok", working = false))
    assertEquals(listOf(Turn("user", "again"), Turn("assistant", "ok")), historyOf(turns))
  }
}
