package dev.medra.app.ui.chat

import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Writing while agents work: what waits above the bar, and what goes as the next message when the turn ends first. */
class QueueTest {
  private fun log(vararg lines: String): List<AssistantEvent> = lines.mapNotNull { AssistantClient.event("data: $it") }

  private fun chat(vararg lines: String): ChatLog {
    var chat = ChatLog()
    log(*lines).forEachIndexed { i, e -> chat = chat.after(i + 1L, e) }
    return chat
  }

  @Test
  fun aLineWaitsUntilAnAgentReadsItAndOneTakenBackIsGone() {
    val turns = chat(
      """{"seq": 1, "type": "message", "text": "la semana", "run": "r1"}""",
      """{"seq": 2, "type": "steer", "text": "{\"id\": \"s1\", \"text\": \"mañanas libres\"}", "run": "r1"}""",
      """{"seq": 3, "type": "steer", "text": "{\"id\": \"s2\", \"text\": \"en inglés\"}", "run": "r1"}""",
      """{"seq": 4, "type": "steer", "text": "{\"id\": \"s3\", \"text\": \"y corto\"}", "run": "r1"}""",
      """{"seq": 5, "type": "steer_read", "text": "{\"ids\": [\"s1\"]}", "run": "r2", "parent": "r1"}""",
      """{"seq": 6, "type": "steer_removed", "text": "{\"id\": \"s2\"}", "run": "r1"}""",
    ).turns
    assertEquals(listOf(SteerLine("y corto", "s3")), queuedLines(turns, emptyList()))
  }

  @Test
  fun whatThePhoneHoldsWaitsTooAndALineTheLogShowsIsNotCountedTwice() {
    val turns = chat(
      """{"seq": 1, "type": "message", "text": "la semana", "run": "r1"}""",
      """{"seq": 2, "type": "steer", "text": "{\"id\": \"s1\", \"text\": \"mañanas libres\"}", "run": "r1"}""",
    ).turns
    val outbox = listOf(Queued(1, "mañanas libres", "s1"), Queued(2, "sin domingo"), Queued(3, "en camino", "s9"))
    assertEquals(listOf("mañanas libres", "sin domingo", "en camino"), queuedLines(turns, outbox).map { it.text })
  }

  @Test
  fun aLineNoAgentReadBeforeTheTurnEndedGoesAsTheNextMessage() {
    val turns = chat(
      """{"seq": 1, "type": "message", "text": "la semana", "run": "r1"}""",
      """{"seq": 2, "type": "steer", "text": "{\"id\": \"s1\", \"text\": \"mañanas libres\"}", "run": "r1"}""",
      """{"seq": 3, "type": "done", "text": "Tu semana.", "run": "r1"}""",
    ).turns
    val waiting = queuedLines(turns, listOf(Queued(1, "sin domingo")))
    assertEquals("mañanas libres\nsin domingo", nextMessage(waiting))
    assertNull(nextMessage(emptyList()))
  }

  @Test
  fun onceTheNextMessageIsInTheLogNothingWaitsAnyMore() {
    val turns = chat(
      """{"seq": 1, "type": "message", "text": "la semana", "run": "r1"}""",
      """{"seq": 2, "type": "steer", "text": "{\"id\": \"s1\", \"text\": \"mañanas libres\"}", "run": "r1"}""",
      """{"seq": 3, "type": "done", "text": "Tu semana.", "run": "r1"}""",
      """{"seq": 4, "type": "message", "text": "mañanas libres", "run": "r2"}""",
      """{"seq": 5, "type": "done", "text": "Hecho.", "run": "r2"}""",
    ).turns
    assertEquals(emptyList<SteerLine>(), queuedLines(turns, emptyList()))
  }
}
