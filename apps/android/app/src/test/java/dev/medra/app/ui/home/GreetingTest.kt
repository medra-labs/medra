package dev.medra.app.ui.home

import dev.medra.app.R
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class GreetingTest {
  @Test fun theGreetingFollowsTheHour() {
    assertEquals(R.string.good_morning, greetingFor(5))
    assertEquals(R.string.good_afternoon, greetingFor(12))
    assertEquals(R.string.good_evening, greetingFor(20))
    assertEquals(R.string.good_evening, greetingFor(3))
  }

  @Test fun theGreetingWaitsForTheNextHourToChange() {
    // At 11:30 the next hour is 30 minutes away, plus a moment to be sure the clock has passed it.
    assertEquals(30 * 60 * 1000L + 500, millisToNextHour(LocalDateTime.of(2026, 10, 18, 11, 30)))
    // Exactly on the hour, a whole hour is left.
    assertEquals(60 * 60 * 1000L + 500, millisToNextHour(LocalDateTime.of(2026, 10, 18, 12, 0)))
    // Across midnight.
    assertEquals(60 * 1000L + 500, millisToNextHour(LocalDateTime.of(2026, 10, 18, 23, 59)))
  }
}
