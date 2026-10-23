package dev.medra.app.learning

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GatherTest {
  private val madrid = ZoneId.of("Europe/Madrid")
  private fun at(h: Int, m: Int = 0, day: Int = 22) = ZonedDateTime.of(2026, 10, day, h, m, 0, 0, madrid).toInstant().toEpochMilli()
  private val hour = 3_600_000L
  private val minute = 60_000L

  @Test
  fun `a time carries its offset, as the server requires`() {
    assertEquals("2026-10-22T23:30:00+02:00", iso(at(23, 30), madrid))
    // After the clocks change it carries the new offset.
    assertEquals("2026-10-26T08:00:00+01:00", iso(at(8, 0, 26), madrid))
  }

  @Test
  fun `the receiver's changes come first and the history fills what it missed`() {
    val heard = listOf(ScreenChange(at(23, 30), false), ScreenChange(at(7, 10, 23), true))
    val history = listOf(ScreenChange(at(23, 30) + 3000, false), ScreenChange(at(22, 0), true), ScreenChange(at(7, 10, 23) + 2000, true))
    val merged = screenChanges(heard, history, 10_000)
    assertEquals(listOf(ScreenChange(at(22, 0), true), ScreenChange(at(23, 30), false), ScreenChange(at(7, 10, 23), true)), merged)
    val item = merged[1].item(madrid)
    assertEquals(setOf("at", "state"), item.keys)
    assertEquals("off", item["state"]!!.jsonPrimitive.content)
  }

  @Test
  fun `app use is summed per app and whole hour, split at the hour, and opens are counted`() {
    val moves = listOf(
      AppMove("com.whatsapp", at(9, 50), true), AppMove("com.whatsapp", at(10, 20), false),
      AppMove("org.medra", at(10, 25), true), AppMove("org.medra", at(10, 30), false),
      AppMove("com.whatsapp", at(10, 40), true), AppMove("com.whatsapp", at(10, 45), false),
      // Still open at the end: it counts until then, but the hour is not over, so it waits.
      AppMove("com.maps", at(11, 50), true),
    )
    val used = appUse(moves, at(9), at(12, 10), hour, skip = setOf("org.medra"))
    assertEquals(
      listOf(
        AppUse("com.whatsapp", at(9), at(10), 600, 1),
        AppUse("com.whatsapp", at(10), at(11), 25 * 60, 1),
        AppUse("com.maps", at(11), at(12), 600, 1),
      ),
      used,
    )
    assertEquals(at(12), lastWhole(at(12, 10), hour))
    val item = used.first().copy(label = "WhatsApp").item(madrid)
    assertEquals(setOf("app", "label", "start", "end", "seconds", "opens"), item.keys)
    assertTrue(item["seconds"]!!.jsonPrimitive.content.toLong() <= 3600)
  }

  @Test
  fun `a screen of an app giving way to another of its own is one stay and one open`() {
    val moves = listOf(AppMove("a", at(9, 0), true), AppMove("a", at(9, 10), false), AppMove("a", at(9, 10) + 500, true), AppMove("a", at(9, 20), false))
    assertEquals(listOf(AppUse("a", at(9), at(10), 1200, 1)), appUse(moves, at(9), at(10, 5), hour))
  }

  @Test
  fun `nothing is summed before an hour is over`() {
    assertTrue(appUse(listOf(AppMove("a", at(9, 5), true)), at(9), at(9, 50), hour).isEmpty())
  }

  @Test
  fun `a notification keeps the app and its category, never what it says`() {
    val item = NoticeSeen(at(8), "com.whatsapp", "WhatsApp", "msg").item(madrid)
    assertEquals(setOf("at", "app", "label", "category"), item.keys)
  }

  @Test
  fun `an all-day event keeps its calendar dates, and its title only when allowed`() {
    val utc = ZonedDateTime.of(2026, 10, 24, 0, 0, 0, 0, ZoneId.of("UTC")).toInstant().toEpochMilli()
    val allDay = CalendarEvent("7-1", utc, utc + 24 * hour, true, "Boda", "Personal").item(titles = false, zone = madrid)
    assertEquals("2026-10-24T00:00:00Z", allDay["start"]!!.jsonPrimitive.content)
    assertFalse("title" in allDay)
    assertEquals(JsonPrimitive(true), allDay["all_day"])
    val timed = CalendarEvent("8-1", at(10), at(11), false, "Dentista", null).item(titles = true, zone = madrid)
    assertEquals("Dentista", timed["title"]!!.jsonPrimitive.content)
    assertEquals(setOf("id", "start", "end", "title"), timed.keys)
  }

  @Test
  fun `fixes cluster into coarse places and only finished visits are sent, never coordinates`() {
    var n = 0
    val id = { "p${++n}" }
    val home = 42.2406 to -8.7207
    val gym = 42.2300 to -8.7100 // about 1.4 km away
    val raw = listOf(
      Fix(at(7), home.first, home.second), Fix(at(7, 30), home.first + 0.0003, home.second), // about 33 m: the same place
      Fix(at(8, 30), gym.first, gym.second), Fix(at(9, 30), gym.first, gym.second + 0.0004),
      Fix(at(10), home.first, home.second),
    )
    var places = emptyList<Place>()
    val placed = raw.map { f -> val (p, next) = placeOf(f, places, 150.0, id); places = next; f to p.id }
    assertEquals(2, places.size)
    val found = visits(placed, 20 * minute, 120 * minute)
    assertEquals(listOf(Visit("p1", at(7), at(7, 30)), Visit("p2", at(8, 30), at(9, 30))), found.closed)
    assertEquals(at(10), found.open)
    val item = found.closed.first().item(madrid)
    assertEquals(setOf("place", "start", "end"), item.keys)
  }

  @Test
  fun `a stop shorter than a visit, or broken by a long gap, is not one`() {
    val placed = listOf(Fix(at(9), 0.0, 0.0) to "a", Fix(at(9, 10), 0.0, 0.0) to "a", Fix(at(9, 30), 1.0, 1.0) to "b", Fix(at(14), 1.0, 1.0) to "b", Fix(at(14, 40), 1.0, 1.0) to "b", Fix(at(15), 0.0, 0.0) to "a")
    val found = visits(placed, 20 * minute, 120 * minute)
    assertEquals(listOf(Visit("b", at(14), at(14, 40))), found.closed)
  }

  @Test
  fun `a batch carries only the kinds with items, by the server's names`() {
    val body = batch(mapOf(SignalKind.Screen to listOf(ScreenChange(at(8), true).item(madrid)), SignalKind.Calendar to emptyList()))
    val signals = body["signals"]!!.jsonObject
    assertEquals(setOf("screen"), signals.keys)
    assertEquals(1, (signals["screen"] as JsonArray).size)
  }

  @Test
  fun `after the server answers, a kind moves on, is dropped or waits`() {
    val answer = JsonObject(mapOf("kinds" to JsonObject(mapOf(
      "screen" to JsonObject(mapOf("stored" to JsonPrimitive(3), "refused" to JsonPrimitive(0), "reason" to kotlinx.serialization.json.JsonNull)),
      "app_use" to JsonObject(mapOf("stored" to JsonPrimitive(2), "refused" to JsonPrimitive(1), "reason" to JsonPrimitive("invalid"))),
      "calendar" to JsonObject(mapOf("stored" to JsonPrimitive(0), "refused" to JsonPrimitive(4), "reason" to JsonPrimitive("off"))),
      "location" to JsonObject(mapOf("stored" to JsonPrimitive(0), "refused" to JsonPrimitive(1), "reason" to JsonPrimitive("server_off"))),
    ))))
    val by = answers(answer)
    assertEquals(AfterSend.MoveOn, afterSend(by["screen"]))
    assertEquals(AfterSend.MoveOn, afterSend(by["app_use"]))
    assertEquals(AfterSend.Drop, afterSend(by["calendar"]))
    assertEquals(AfterSend.Drop, afterSend(by["location"]))
    assertEquals(AfterSend.Keep, afterSend(by["notifications"]))
    assertNull(by["notifications"])
  }
}
