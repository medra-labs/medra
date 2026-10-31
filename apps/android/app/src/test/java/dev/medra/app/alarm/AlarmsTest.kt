package dev.medra.app.alarm

import dev.medra.app.data.Offline
import dev.medra.app.data.offlineRule
import dev.medra.app.ui.alarms.addAction
import dev.medra.app.ui.alarms.hasOffset
import dev.medra.app.ui.alarms.moveAction
import dev.medra.app.ui.alarms.newAlarm
import dev.medra.app.ui.alarms.orderedActions
import dev.medra.app.ui.alarms.removeAction
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Despertador's alarms on the phone (Alarms.kt, ui/alarms/AlarmEdit.kt): every kind of part, every kind of ring. */
class AlarmsTest {
  private val zone = ZoneId.of("Europe/Madrid")
  // Thursday 2026-10-29 at 22:00.
  private val thursdayNight = ZonedDateTime.of(2026, 10, 29, 22, 0, 0, 0, zone)

  @Test
  fun every_kind_of_part_has_its_place_what_the_phone_does_and_whether_it_confirms() {
    // kind -> (where it runs, what the phone does, its group, whether the house confirms it, whether it waits for Parar)
    val table = mapOf(
      "sound" to listOf(ActionPlace.Phone, PhoneDoes.Sound, "phone", false, false),
      "vibrate" to listOf(ActionPlace.Phone, PhoneDoes.Vibrate, "phone", false, false),
      "ring" to listOf(ActionPlace.Phone, PhoneDoes.Ring, "phone", false, false),
      "ha_light" to listOf(ActionPlace.Server, PhoneDoes.Nothing, "home_assistant", true, false),
      "ha_script" to listOf(ActionPlace.Server, PhoneDoes.Nothing, "home_assistant", true, false),
      "ha_tv" to listOf(ActionPlace.Server, PhoneDoes.Nothing, "home_assistant", true, false),
      "ha_switch" to listOf(ActionPlace.Server, PhoneDoes.Nothing, "home_assistant", true, false),
      "tv_page" to listOf(ActionPlace.Server, PhoneDoes.Nothing, "tv", true, false),
      "words" to listOf(ActionPlace.Server, PhoneDoes.Nothing, "medra", false, false),
      "speech" to listOf(ActionPlace.Server, PhoneDoes.Speak, "medra", false, true),
      "music_app" to listOf(ActionPlace.Phone, PhoneDoes.MusicApp, "music", false, false),
      "music_file" to listOf(ActionPlace.Phone, PhoneDoes.MusicFile, "music", false, false),
    )
    assertEquals(table.keys, ACTION_RULES.keys)
    for ((kind, want) in table) {
      val r = ruleOf(kind)
      assertEquals(kind, want, listOf(r.place, r.does, r.group, r.confirms, r.onDismiss))
      assertTrue("$kind's group is offered", r.group in GROUP_ORDER)
    }
    // An unknown kind from a newer server: the server's, nothing on the phone.
    assertEquals(PhoneDoes.Nothing, ruleOf("sprinkler").does)
  }

  @Test
  fun the_ring_never_goes_and_only_the_house_waiting_kind_can_stay_silent() {
    val table = listOf(
      Triple(RingKind.Always, RingAnswer.Got("verified"), Fire.Ring),
      Triple(RingKind.Always, RingAnswer.NoAnswer, Fire.Ring),
      Triple(RingKind.UnlessConfirmed, RingAnswer.Got("verified"), Fire.Silent),
      Triple(RingKind.UnlessConfirmed, RingAnswer.Got("disarmed"), Fire.Silent),
      Triple(RingKind.UnlessConfirmed, RingAnswer.Got("armed"), Fire.Ring),
      Triple(RingKind.UnlessConfirmed, RingAnswer.Got(null), Fire.Ring),
      Triple(RingKind.UnlessConfirmed, RingAnswer.NoAnswer, Fire.Ring),
    )
    for ((kind, answer, want) in table) assertEquals("$kind $answer", want, fireOf(kind, answer))
    assertEquals(RingKind.UnlessConfirmed, ringKindOf("unless_confirmed"))
    assertEquals(RingKind.Always, ringKindOf("whatever"))
    assertFalse(canRemove(AlarmAction(kind = "ring", removable = true)))
    assertTrue(canRemove(AlarmAction(kind = "ha_light")))
  }

  @Test
  fun the_phone_sets_each_armed_ring_ahead_once_and_the_house_kind_a_grace_later() {
    val now = 1_000_000L
    val list = RingList(
      listOf(
        PlannedRing("a", nightId = "a:1", ringAtEpoch = now + 600, ring = "always"),
        PlannedRing("b", nightId = "b:1", ringAtEpoch = now + 600, ring = "unless_confirmed"),
        PlannedRing("c", nightId = "c:1", ringAtEpoch = now + 600, state = "verified"),
        PlannedRing("d", nightId = "d:1", ringAtEpoch = now - 60),
        PlannedRing("a", nightId = "a:1", ringAtEpoch = now + 900),
      ),
      graceSeconds = 120,
    )
    val set = ringsToSet(list, now * 1000)
    assertEquals(listOf("a:1" to (now + 600) * 1000, "b:1" to (now + 720) * 1000), set.map { it.first.nightId to it.second })
  }

  @Test
  fun fixed_time_alarms_ring_from_the_phone_alone_on_their_days() {
    val alarms = listOf(
      Alarm(id = "gym", name = "Gimnasio", time = "18:30", days = listOf(1, 3, 5), actions = listOf(AlarmAction(kind = "speech"))),
      Alarm(id = "once", name = "Siesta", time = "16:00"),
      Alarm(id = "off", time = "07:00", on = false),
      Alarm(id = "trial", time = "07:00", mode = "shadow"),
      Alarm(id = "norms", time = "07:00", norms = "Si llueve, antes"),
      Alarm(id = "house", time = "07:00", ring = "unless_confirmed"),
    )
    val rings = localRings(alarms, thursdayNight, 8).associateBy { it.alarm }
    assertEquals(setOf("gym", "once"), rings.keys)
    // Friday is a gym day; Thursday 18:30 has passed.
    assertEquals(ZonedDateTime.of(2026, 10, 30, 18, 30, 0, 0, zone).toEpochSecond(), rings.getValue("gym").ringAtEpoch)
    assertTrue(rings.getValue("gym").speech)
    assertEquals("gym@2026-10-30T18:30", rings.getValue("gym").nightId)
    assertEquals(ZonedDateTime.of(2026, 10, 30, 16, 0, 0, 0, zone).toEpochSecond(), rings.getValue("once").ringAtEpoch)
    assertNull(nextLocalRing("25:00", emptyList(), thursdayNight))
  }

  @Test
  fun the_night_line_labels_never_overlap_at_any_span_or_width() {
    val from = ZonedDateTime.of(2026, 10, 29, 21, 0, 0, 0, zone).toEpochSecond()
    val label = 40f
    // (hours of span, width in dp) -> the step in hours, and the first labels when it matters
    val table = listOf(
      Triple(13, 360f, 2), // a night on a phone: every two hours
      Triple(13, 700f, 1),
      Triple(4, 360f, 1),
      Triple(43, 360f, 6), // two days ahead, the strip of s1h.png
      Triple(43, 200f, 12),
      Triple(48, 120f, 24),
    )
    for ((hours, width, step) in table) {
      val ticks = nightTicks(from, from + hours * 3600L, width, label, zone)
      val gaps = ticks.zipWithNext { a, b -> (b.first - a.first) / 3600 }.distinct()
      assertEquals("$hours h at $width dp", listOf(step.toLong()), gaps.ifEmpty { listOf(step.toLong()) })
      // Labels apart by at least their own width plus the gap, on the line's own scale.
      val dpPerSecond = width / (hours * 3600f)
      ticks.zipWithNext { a, b -> assertTrue("$hours h at $width dp overlap", (b.first - a.first) * dpPerSecond >= label) }
      assertTrue(ticks.isNotEmpty())
    }
    assertEquals(listOf("21:00", "23:00", "01:00", "03:00", "05:00", "07:00", "09:00"), nightTicks(from, from + 13 * 3600L, 360f, label, zone).map { it.second })
    // No room for a single step: no labels rather than a strip.
    assertEquals(emptyList<Pair<Long, String>>(), nightTicks(from, from + 400 * 3600L, 100f, label, zone))
    assertEquals(emptyList<Pair<Long, String>>(), nightTicks(from, from, 360f, label, zone))
  }

  @Test
  fun the_words_of_a_dismissed_alarm_are_played_said_or_left_to_the_tv() {
    val table = listOf(
      null to SpeakHow.Nothing,
      SpeechReply("Buenas", "/alarms/a/speech/1.mp3", "elevenlabs", "phone") to SpeakHow.Audio,
      SpeechReply("Buenas", null, "phone", "phone") to SpeakHow.PhoneVoice,
      SpeechReply("Buenas", "/x.mp3", "edge", "tv") to SpeakHow.Tv,
      SpeechReply("", null, "phone", "phone") to SpeakHow.Nothing,
    )
    for ((reply, want) in table) assertEquals("$reply", want, speakHow(reply))
  }

  @Test
  fun the_editor_adds_and_takes_parts_and_the_ring_stays_last() {
    var a = newAlarm("Clase")
    a = addAction(a, ActionChoice("ha_light", "Luz", args = JsonObject(mapOf("entity" to JsonPrimitive("light.cuarto")))), -30)
    a = addAction(a, ActionChoice("speech", "Buenos días"), -10)
    a = addAction(a, ActionChoice("sound", "Sonido"), 0)
    assertEquals(listOf("ha_light", "sound", "speech", "ring"), orderedActions(a.actions).map { it.kind })
    // What happens on dismissal has no offset, whatever was asked.
    assertEquals(0, orderedActions(a.actions).first { it.kind == "speech" }.offsetMinutes)
    assertFalse(hasOffset(orderedActions(a.actions)[2]))
    // The ring cannot be removed nor moved.
    assertEquals(a.actions.size, removeAction(a, 3).actions.size)
    assertEquals(a, moveAction(a, 3, -20))
    // A part moves and the order follows its offset.
    a = moveAction(a, 1, -45)
    assertEquals(listOf("sound", "ha_light", "speech", "ring"), orderedActions(a.actions).map { it.kind })
    a = removeAction(a, 0)
    assertEquals(listOf("ha_light", "speech", "ring"), orderedActions(a.actions).map { it.kind })
    // The speech keeps its norms and voice; no voice leaves no key behind.
    val speech = withSpeech(orderedActions(a.actions)[1], " Salúdame por mi nombre ", null)
    assertEquals("Salúdame por mi nombre", speechNorms(speech))
    assertFalse("voice" in speech.args)
  }

  @Test
  fun the_alarms_are_kept_to_show_offline_and_their_rings_are_live() {
    assertTrue(offlineRule("GET", "/alarms") is Offline.Keep)
    assertEquals(Offline.Live, offlineRule("GET", "/alarms/rings"))
    assertEquals(Offline.Background, offlineRule("POST", "/alarms/rings"))
    assertEquals(Offline.Refuse, offlineRule("POST", "/alarms/a1/dismissed"))
  }
}
