package dev.medra.app.ui.chat

import dev.medra.app.data.OpenUiSessions
import org.junit.Assert.assertEquals
import org.junit.Test

/** A tap that asks the agent becomes the person's message: the bubble shows its words, and the agent also gets its context. */
class SpokenTest {
  @Test
  fun theBubbleShowsTheWordsOfATapAndNotItsContext() {
    val said = OpenUiSessions.say("Enséñame más guantes como este", "Venum Challenger")
    assertEquals("Enséñame más guantes como este\n\nContext: \"Venum Challenger\"", said)
    assertEquals("Enséñame más guantes como este", spoken(said))
  }

  @Test
  fun aWrittenMessageIsShownWhole() {
    assertEquals("hola", spoken("hola"))
    assertEquals("Context: es lo que importa", spoken("Context: es lo que importa"))
  }
}
