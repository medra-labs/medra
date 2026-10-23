package dev.medra.app.ui.chat

import dev.medra.app.R
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import org.junit.Assert.assertEquals
import org.junit.Test

/** A turn that failed on the server reads the phone's own words for its cause, never the server's English line. */
class TurnFailedWordsTest {
  @Test
  fun everyCauseHasThePhonesOwnWords() {
    val failed = AssistantClient.event("""data: {"type": "error", "text": "The server restarted while this was working.", "cause": "interrupted"}""")
    assertEquals(AssistantEvent.Failed("The server restarted while this was working.", "interrupted"), failed)
    assertEquals(R.string.run_interrupted, turnFailedWords("interrupted"))
    assertEquals(R.string.run_failed, turnFailedWords("provider"))
    assertEquals(R.string.run_failed, turnFailedWords(null))
  }
}
