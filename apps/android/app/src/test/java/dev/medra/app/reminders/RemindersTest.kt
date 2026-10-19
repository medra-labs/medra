package dev.medra.app.reminders

import dev.medra.app.ui.apps.shifted
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemindersTest {
  private val zone = ZoneId.of("Europe/Madrid")

  private fun at(text: String) = ZonedDateTime.of(LocalDateTime.parse(text), zone)

  @Test
  fun theNextReminderIsTheNextTimeOnADueDay() {
    // 2026-10-19 is a Monday.
    assertEquals(at("2026-10-19T11:00"), nextAt(at("2026-10-19T10:30"), listOf("09:00", "11:00", "13:00"), (1..7).toList()))
    assertEquals(at("2026-10-20T09:00"), nextAt(at("2026-10-19T21:30"), listOf("09:00", "21:00"), (1..7).toList()))
    // Only on Wednesdays and Fridays.
    assertEquals(at("2026-10-21T20:00"), nextAt(at("2026-10-19T08:00"), listOf("20:00"), listOf(3, 5)))
    assertNull(nextAt(at("2026-10-19T08:00"), listOf("nonsense"), listOf(1)))
  }

  @Test
  fun aTimeMovesWithinTheDay() {
    assertEquals("08:30", shifted("08:00", 30))
    assertEquals("23:30", shifted("00:00", -30))
  }
}
