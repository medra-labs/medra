package dev.medra.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplySplitTest {
  private val reply = "Here you go.\n\n```openui-lang\nroot = Reply([a])\na = Text(\"x\")\n```\n\nThat is all."

  @Test
  fun wordsAroundAScreenStayWords() {
    val r = ReplySplit.of(reply)
    assertEquals("Here you go.", r.before)
    assertEquals("root = Reply([a])\na = Text(\"x\")\n", r.code)
    assertEquals("That is all.", r.after)
  }

  @Test
  fun aReplyWithoutAFenceIsOnlyWords() {
    val r = ReplySplit.of("Hola, ¿en qué te ayudo?")
    assertEquals("Hola, ¿en qué te ayudo?", r.before)
    assertNull(r.code)
  }

  @Test
  fun everyPrefixOfAReplyReadsWithoutFailing() {
    for (i in 0..reply.length) {
      val r = ReplySplit.of(reply.substring(0, i))
      // While the fence is still being written, no half of it leaks into the words.
      assert(!r.before.contains("`")) { "prefix $i: ${r.before}" }
    }
  }

  @Test
  fun anUnfinishedBlockRunsToTheEnd() {
    val r = ReplySplit.of("Look:\n```openui-lang\nroot = Reply([a")
    assertEquals("Look:", r.before)
    assertEquals("root = Reply([a", r.code)
    assertEquals("", r.after)
  }
}
