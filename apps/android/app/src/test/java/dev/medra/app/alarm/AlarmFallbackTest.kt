package dev.medra.app.alarm

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/** The phone's side of the dead man's switch: the alarm the system holds, its switch, and setting it again. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class AlarmFallbackTest {
  private val context: Context = ApplicationProvider.getApplicationContext()
  private val alarms get() = shadowOf(context.getSystemService(AlarmManager::class.java))
  private val night = "2026-10-26T06:40"
  // Ahead of the real clock, since setting again after a restart reads it.
  private val ring = System.currentTimeMillis() / 1000 + 3600
  private val at = (ring + 900) * 1000
  private val now = System.currentTimeMillis()
  private val armed = Tonight(ring, 900, "armed", night)

  @Before
  fun clean() {
    ShadowAlarmManager.setCanScheduleExactAlarms(true)
    AlarmFallback.setOn(context, true)
    AlarmFallback.cancel(context)
  }

  @Test
  fun an_armed_night_sets_an_alarm_clock_at_ring_plus_grace_and_disarmed_or_verified_cancels_it() {
    AlarmFallback.apply(context, armed, now)
    val set = alarms.peekNextScheduledAlarm()
    assertNotNull(set)
    assertEquals(at, set!!.triggerAtTime)
    assertNotNull("an alarm clock, shown by the system", set.alarmClockInfo)
    assertEquals(KeptAlarm(night, at), AlarmFallback.kept(context))
    for (state in listOf("verified", "disarmed", "off")) {
      AlarmFallback.apply(context, armed, now)
      AlarmFallback.apply(context, armed.copy(state = state), now)
      assertNull(state, alarms.peekNextScheduledAlarm())
      assertNull(state, AlarmFallback.kept(context))
    }
  }

  @Test
  fun without_exact_alarms_it_is_still_set_inexact() {
    ShadowAlarmManager.setCanScheduleExactAlarms(false)
    assertFalse(AlarmFallback.canExact(context))
    AlarmFallback.apply(context, armed, now)
    val set = alarms.peekNextScheduledAlarm()
    assertNotNull(set)
    assertNull(set!!.alarmClockInfo)
    assertNotNull(AlarmFallback.exactSettings(context))
  }

  @Test
  fun the_switch_off_cancels_and_on_by_default() {
    assertTrue(AlarmFallback.isOn(context))
    AlarmFallback.apply(context, armed, now)
    AlarmFallback.setOn(context, false)
    assertNull(alarms.peekNextScheduledAlarm())
    AlarmFallback.apply(context, armed, now)
    assertNull(alarms.peekNextScheduledAlarm())
  }

  @Test
  fun every_rearming_broadcast_sets_the_kept_alarm_and_its_snooze_again() {
    for (action in REARM_ACTIONS) {
      AlarmFallback.apply(context, armed, now)
      AlarmFallback.snooze(context, night, nowMillis = at)
      // A restart drops every alarm; only what is kept is left.
      for (a in alarms.scheduledAlarms.toList()) a.operation?.let { context.getSystemService(AlarmManager::class.java).cancel(it) }
      assertNull(alarms.peekNextScheduledAlarm())
      AlarmFallbackRearmReceiver().onReceive(context, Intent(action))
      val times = alarms.scheduledAlarms.map { it.triggerAtTime }.sorted()
      assertEquals(action, listOf(at, at + AlarmFallback.settings.snoozeMinutes * 60_000L), times)
      AlarmFallback.cancel(context)
    }
    // Something else does not.
    AlarmFallback.apply(context, armed, now)
    for (a in alarms.scheduledAlarms.toList()) a.operation?.let { context.getSystemService(AlarmManager::class.java).cancel(it) }
    AlarmFallbackRearmReceiver().onReceive(context, Intent("android.intent.action.SCREEN_ON"))
    assertNull(alarms.peekNextScheduledAlarm())
  }
}
