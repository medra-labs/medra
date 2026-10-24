package dev.medra.app.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The dead man's switch's rules (AlarmRules.kt): when it rings, when it is set, and what is set again. */
class AlarmRulesTest {
  private val night = "2026-10-26T06:40"
  private val ring = 1_793_000_000L // seconds

  private fun got(state: String, id: String? = night) = ServerAnswer.Got(Tonight(ring, 900, state, id))

  @Test
  fun the_alarm_rings_unless_the_server_says_this_night_needs_none() {
    // (answer when the alarm fires) -> what the phone does, for the night it was set for.
    val table: List<Pair<ServerAnswer, Fire>> = listOf(
      got("verified") to Fire.Silent,
      got("disarmed") to Fire.Silent,
      got("off", null) to Fire.Silent,
      got("armed") to Fire.Ring,
      // A mark for another night (a late check, a time worked out again) does not silence this one.
      got("verified", "2026-10-27T06:40") to Fire.Ring,
      got("disarmed", "2026-10-25T07:00") to Fire.Ring,
      ServerAnswer.Error to Fire.Ring,
      ServerAnswer.Timeout to Fire.Ring,
      ServerAnswer.NoNetwork to Fire.Ring,
    )
    for ((answer, expected) in table) assertEquals("$answer", expected, onFire(night, answer))
  }

  @Test
  fun every_state_the_phone_set_an_alarm_for_meets_every_answer() {
    // Whatever the night was when the phone set it, only the answer at the moment it fires decides.
    for (setFor in Tonight.STATES) {
      val armed = plan(Tonight(ring, 900, setFor, night), on = true, nowMillis = 0)
      assertEquals(setFor, if (setFor == "armed") Plan.Set((ring + 900) * 1000, night) else Plan.Cancel, armed)
      for (answer in listOf(got("verified"), got("disarmed"), got("off", null))) assertEquals(Fire.Silent, onFire(night, answer))
      for (answer in listOf(got("armed"), ServerAnswer.Error, ServerAnswer.Timeout, ServerAnswer.NoNetwork)) assertEquals(Fire.Ring, onFire(night, answer))
    }
  }

  @Test
  fun only_an_armed_night_ahead_with_the_switch_on_sets_the_alarm_at_ring_plus_grace() {
    val armed = Tonight(ring, 900, "armed", night)
    assertEquals(Plan.Set((ring + 900) * 1000, night), plan(armed, on = true, nowMillis = ring * 1000))
    assertEquals(Plan.Cancel, plan(armed, on = false, nowMillis = 0))
    assertEquals(Plan.Cancel, plan(armed, on = true, nowMillis = (ring + 900) * 1000)) // already past
    assertEquals(Plan.Cancel, plan(armed.copy(ringAtEpoch = null), on = true, nowMillis = 0))
    assertEquals(Plan.Cancel, plan(armed.copy(nightId = null), on = true, nowMillis = 0))
    assertEquals(Plan.Set(ring * 1000, night), plan(armed.copy(graceSeconds = -5), on = true, nowMillis = 0))
  }

  @Test
  fun tonight_is_read_from_the_server_and_nonsense_is_no_answer() {
    assertEquals(Tonight(ring, 900, "armed", night), Tonight.parse("""{"ring_at_epoch":$ring,"grace_seconds":900,"state":"armed","night_id":"$night","more":1}"""))
    assertEquals(Tonight(null, 900, "off", null), Tonight.parse("""{"ring_at_epoch":null,"grace_seconds":900,"state":"off","night_id":null}"""))
    assertNull(Tonight.parse("""{"state":"ringing"}"""))
    assertNull(Tonight.parse("<html>"))
  }

  @Test
  fun what_is_set_again_is_whatever_is_still_ahead() {
    val kept = KeptAlarm(night, 2_000L, 3_000L)
    assertEquals(Rearm(Plan.Set(2_000L, night), Plan.Set(3_000L, night)), rearm(kept, on = true, nowMillis = 1_000L))
    assertEquals(Rearm(null, Plan.Set(3_000L, night)), rearm(kept, on = true, nowMillis = 2_500L))
    assertEquals(Rearm(null, null), rearm(kept, on = true, nowMillis = 3_000L))
    assertEquals(Rearm(null, null), rearm(kept, on = false, nowMillis = 0L))
    assertEquals(Rearm(null, null), rearm(null, on = true, nowMillis = 0L))
    assertEquals(Rearm(Plan.Set(2_000L, night), null), rearm(kept.copy(snoozeAtMillis = null), on = true, nowMillis = 0L))
  }

  @Test
  fun it_is_set_again_after_a_restart_a_clock_or_zone_change_an_update_and_exact_alarms_allowed() {
    assertEquals(
      setOf(
        "android.intent.action.BOOT_COMPLETED",
        "android.intent.action.TIME_SET",
        "android.intent.action.TIMEZONE_CHANGED",
        "android.intent.action.MY_PACKAGE_REPLACED",
        "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
      ),
      REARM_ACTIONS,
    )
  }

  @Test
  fun `a ring always has a way to stop it, through its notification or its own screen`() {
    assertEquals(RingFace.Notification, ringFace(canNotify = true))
    assertEquals(RingFace.Screen, ringFace(canNotify = false))
  }
}
