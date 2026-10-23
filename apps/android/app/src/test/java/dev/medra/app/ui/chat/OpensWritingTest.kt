package dev.medra.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/** Every way a conversation opens, and whether it opens with the keyboard up. */
class OpensWritingTest {
  private data class Way(val name: String, val id: String?, val opening: String?, val writes: Boolean)

  private val ways = listOf(
    Way("the home's Pregunta", null, null, true),
    Way("New conversation in the list", null, null, true),
    Way("the Ask widget", null, null, true),
    Way("Talk on an agent", null, null, true),
    Way("a suggestion of the day card that sends its words", null, "¿Qué tiempo hace?", false),
    Way("a conversation from the list", "c1", null, false),
    Way("a conversation from a notification", "c2", null, false),
    Way("a blank opening counts as nothing to send", null, "  ", true),
  )

  @Test
  fun everyWayInOpensWritingOnlyWhenTheConversationIsNewAndEmpty() {
    for (way in ways) assertEquals(way.name, way.writes, opensWritingIn(way.id, way.opening, ChatSettings()))
  }

  @Test
  fun theSettingTurnsItOffForEveryWay() {
    for (way in ways) assertEquals(way.name, false, opensWritingIn(way.id, way.opening, ChatSettings(keyboardOnNew = false)))
  }
}
