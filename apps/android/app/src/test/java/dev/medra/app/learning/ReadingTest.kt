package dev.medra.app.learning

import dev.medra.app.settings.LearningSettings
import dev.medra.app.ui.chat.shownDepth
import java.time.ZoneId
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the person reads in Medra (learning/Reading.kt): asks found in what they type, how far and how long an answer was read. */
class ReadingTest {
  private val phrases = LearningSettings().readingAsks

  // What the person typed and what it asks of the answer's form. Spanish and English, with or without accents and case.
  private val asks = listOf(
    "Más corto, por favor" to listOf("shorter"),
    "mas corto" to listOf("shorter"),
    "Hazlo MÁS BREVE" to listOf("shorter"),
    "shorter please" to listOf("shorter"),
    "Dímelo con más detalle" to listOf("longer"),
    "can you elaborate?" to listOf("longer"),
    "ponlo con una tabla" to listOf("visual"),
    "as a table" to listOf("visual"),
    "solo dime la hora" to listOf("text"),
    "just tell me" to listOf("text"),
    "más corto y con tabla" to listOf("shorter", "visual"),
    // Whole words only: a longer word that starts like a phrase is not it.
    "un cortometraje más cortometraje" to emptyList(),
    "¿qué tiempo hace?" to emptyList(),
    "" to emptyList(),
  )

  @Test
  fun `what the person types asks for another form only by whole phrases, in both languages`() {
    for ((text, expected) in asks) assertEquals(text, expected, askedIn(text, phrases))
  }

  @Test
  fun `every phrase in the settings is found as it is written`() {
    for ((kind, list) in phrases) for (p in list) assertTrue("$kind: $p", kind in askedIn("Oye, $p.", phrases))
  }

  @Test
  fun `an answer's depth is the furthest it showed, and its time only while it was in view`() {
    val watch = AnswerWatch()
    watch.view(0, mapOf("c1:0" to 0.4))
    watch.view(5_000, mapOf("c1:0" to 0.9, "c1:1" to 0.1))
    watch.view(8_000, mapOf("c1:1" to 0.2)) // c1:0 left the view
    watch.pause(10_000) // the app went to the background
    watch.view(60_000, mapOf("c1:1" to 0.3))
    val ended = watch.endAll(62_000, minSeconds = 1.0)
    assertEquals(0.9 to 8.0, ended["c1:0"])
    assertEquals(0.3 to 7.0, ended["c1:1"])
    // Told once: nothing is left after it.
    assertTrue(watch.endAll(70_000, 1.0).isEmpty())
  }

  @Test
  fun `an answer barely in view is not told`() {
    val watch = AnswerWatch()
    watch.view(0, mapOf("c1:0" to 1.0))
    assertNull(watch.endAll(500, minSeconds = 1.0)["c1:0"])
  }

  @Test
  fun `how far down an item shows, from its top at the bottom edge to its end in view`() {
    assertEquals(0.0, shownDepth(offset = 1000, size = 400, end = 1000), 0.0)
    assertEquals(0.5, shownDepth(offset = 800, size = 400, end = 1000), 0.0)
    assertEquals(1.0, shownDepth(offset = -200, size = 400, end = 1000), 0.0)
    assertEquals(1.0, shownDepth(offset = 0, size = 0, end = 1000), 0.0)
  }

  @Test
  fun `a reading item is what the server's reading kind takes`() {
    val zone = ZoneId.of("Europe/Madrid")
    val at = 1_792_000_000_000L
    val answer = ReadingSeen(at, ReadingEvent.ANSWER, "c1:3", depth = 1.2, seconds = 12.5, device = "phone").item(zone)
    assertEquals(setOf("at", "event", "ref", "depth", "seconds", "device"), answer.keys)
    assertEquals(1.0, (answer["depth"] as JsonPrimitive).content.toDouble(), 0.0)
    assertTrue((answer["at"] as JsonPrimitive).content.endsWith("+01:00") || (answer["at"] as JsonPrimitive).content.endsWith("+02:00"))
    val screen = ReadingSeen(at, ReadingEvent.SCREEN, "c1:3", opened = false).item(zone)
    assertEquals("false", (screen["opened"] as JsonPrimitive).content)
    val asked = ReadingSeen(at, ReadingEvent.ASKED, null, asked = "shorter").item(zone)
    assertEquals(setOf("at", "event", "asked"), asked.keys)
  }
}
