package dev.medra.app.ui.render.sandbox

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Back inside an app goes to the part first and stops when it closed something; what the person typed in the part is kept
 * with the app until it is saved (docs/SANDBOX.md, "Back and drafts"). The bridge's side is in bridge.test.mjs.
 */
class SandboxDraftsTest {
  private val kept = HashMap<String, String>()
  private val drafts = SandboxDrafts({ kept[it] }, { k, v -> if (v == null) kept.remove(k) else kept[k] = v }, maxChars = 200)

  @Test
  fun aDraftIsKeptPerAppAndComesBackAsItWasTyped() {
    drafts.save("peliculas", buildJsonObject { put("titulo", "Perfect Days"); put("nota", "") })
    assertEquals(JsonObject(mapOf("titulo" to JsonPrimitive("Perfect Days"))), drafts.load("peliculas"))
    assertEquals(JsonObject(emptyMap()), drafts.load("agua"))
  }

  @Test
  fun aSaveLetsTheDraftGoAndOnlyTextIsKept() {
    drafts.save("peliculas", buildJsonObject { put("titulo", "Perfect Days") })
    drafts.save("peliculas", JsonObject(emptyMap()))
    assertEquals(JsonObject(emptyMap()), drafts.load("peliculas"))
    drafts.save("peliculas", buildJsonObject { put("year", 2024); put("titulo", "Dune") })
    assertEquals(JsonObject(mapOf("titulo" to JsonPrimitive("Dune"))), drafts.load("peliculas"))
    // Too long to keep: nothing is kept rather than half of it.
    drafts.save("peliculas", buildJsonObject { put("titulo", "x".repeat(500)) })
    assertEquals(JsonObject(emptyMap()), drafts.load("peliculas"))
  }

  @Test
  fun backStopsAtThePartOnlyWhenItClosedSomething() {
    assertTrue(closedSomething("true"))
    assertFalse(closedSomething("false"))
    assertFalse(closedSomething("null"))
    assertFalse(closedSomething(null))
  }
}
