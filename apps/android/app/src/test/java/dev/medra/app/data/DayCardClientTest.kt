package dev.medra.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DayCardClientTest {
  private val body = """{"date":"2026-10-18","agent":"planner","screen":"root = Reply([a])\na = Heading(\"Hi\", 1)","created_at":"2026-10-18T12:07:29+02:00","tools_used":["notes_list"]}"""

  @Test
  fun aCardIsRead() {
    val card = DayCardClient.card(body)!!
    assertEquals("2026-10-18", card.date)
    assertEquals("2026-10-18T12:07:29+02:00", card.createdAt)
    assertEquals("root = Reply([a])\na = Heading(\"Hi\", 1)", card.screen)
  }

  @Test
  fun whatIsNotACardIsNone() {
    assertNull(DayCardClient.card("not json"))
    assertNull(DayCardClient.card("""{"date":"2026-10-18"}"""))
    assertNull(DayCardClient.card("""{"screen":"  "}"""))
  }

  @Test
  fun eachAnswerOfTheBackendMeansOneThing() {
    assertEquals(DayCardResult.Card(DayCardClient.card(body)!!), DayCardClient.result(200, body))
    assertEquals(DayCardResult.Missing, DayCardClient.result(200, "{}"))
    assertEquals(DayCardResult.Missing, DayCardClient.result(404, """{"detail":"the day card is turned off"}"""))
    assertEquals(DayCardResult.TooSoon, DayCardClient.result(429, ""))
    assertEquals(DayCardResult.Unavailable, DayCardClient.result(500, ""))
    assertEquals(DayCardResult.Unavailable, DayCardClient.result(502, "bad gateway"))
  }
}
