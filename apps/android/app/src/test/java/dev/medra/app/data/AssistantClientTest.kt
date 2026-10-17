package dev.medra.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AssistantClientTest {
  @Test
  fun eachKindOfEventIsRead() {
    assertEquals(AssistantEvent.Delta("ro\"ot"), AssistantClient.event("""data: {"type": "delta", "text": "ro\"ot"}"""))
    assertEquals(AssistantEvent.Retry, AssistantClient.event("""data: {"type": "retry", "text": ""}"""))
    assertEquals(AssistantEvent.Status("Looking at the weather"), AssistantClient.event("""data: {"type": "status", "text": "Looking at the weather"}"""))
    assertEquals(AssistantEvent.Done("all"), AssistantClient.event("""data: {"type": "done", "text": "all"}"""))
    assertEquals(AssistantEvent.Failed("boom"), AssistantClient.event("""data: {"type": "error", "text": "boom"}"""))
  }

  @Test
  fun blankSeparatorsAndUnknownTypesAreIgnored() {
    assertNull(AssistantClient.event(""))
    assertNull(AssistantClient.event("""data: {"type": "ping", "text": ""}"""))
  }
}
