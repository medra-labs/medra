package dev.medra.app.data

import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AssistantClientTest {
  @Test
  fun eachKindOfEventIsRead() {
    assertEquals(AssistantEvent.Delta("ro\"ot"), AssistantClient.event("""data: {"type": "delta", "text": "ro\"ot"}"""))
    assertEquals(AssistantEvent.Retry, AssistantClient.event("""data: {"type": "retry", "text": ""}"""))
    assertEquals(AssistantEvent.Status("Looking at the weather"), AssistantClient.event("""data: {"type": "status", "text": "Looking at the weather"}"""))
    // The question travels as JSON inside the event's text.
    val inner = kotlinx.serialization.json.buildJsonObject { put("id", "ask1"); put("title", "Saving to a note"); put("detail", "name: gym") }.toString()
    val line = "data: " + kotlinx.serialization.json.buildJsonObject { put("type", "ask"); put("text", inner) }.toString()
    assertEquals(AssistantEvent.Ask("ask1", "Saving to a note", "name: gym"), AssistantClient.event(line))
    assertEquals(AssistantEvent.Done("all"), AssistantClient.event("""data: {"type": "done", "text": "all"}"""))
    assertEquals(AssistantEvent.Failed("boom"), AssistantClient.event("""data: {"type": "error", "text": "boom"}"""))
  }

  @Test
  fun blankSeparatorsAndUnknownTypesAreIgnored() {
    assertNull(AssistantClient.event(""))
    assertNull(AssistantClient.event("""data: {"type": "ping", "text": ""}"""))
  }

  @Test
  fun aQuestionCarriesWhatTheCallDoesWhenTheBackendSaysSo() {
    val inner = kotlinx.serialization.json.buildJsonObject { put("id", "ask2"); put("title", "Sending a message"); put("detail", "to: ana"); put("effect", "external"); put("undoable", false) }.toString()
    val line = "data: " + kotlinx.serialization.json.buildJsonObject { put("type", "ask"); put("text", inner) }.toString()
    assertEquals(AssistantEvent.Ask("ask2", "Sending a message", "to: ana", effect = "external", undoable = false), AssistantClient.event(line))
  }
}
