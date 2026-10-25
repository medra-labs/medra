package dev.medra.app.routines

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A routine's steps on the phone (PhoneSteps.kt), over the whole table of actions the server sends (wake/phone_steps.py). */
class PhoneStepsTest {
  private fun row(action: String, args: String) = Json.parseToJsonElement("""{"id":"p1","action":"$action","args":$args,"run":"s1"}""")

  // Every action the server sends, in its shape, with what the phone reads it as.
  private val table: List<Pair<String, PhoneStep?>> = listOf(
    row("dnd", """{"on":true}""").toString() to PhoneStep.Dnd("p1", true),
    row("dnd", """{"on":false}""").toString() to PhoneStep.Dnd("p1", false),
    row("dnd", """{"on":"yes"}""").toString() to null,
    row("ringer", """{"mode":"silent"}""").toString() to PhoneStep.Ringer("p1", "silent"),
    row("ringer", """{"mode":"loud"}""").toString() to null,
    row("volume", """{"stream":"alarm","level":40}""").toString() to PhoneStep.Volume("p1", "alarm", 40),
    row("volume", """{"stream":"tv","level":40}""").toString() to null,
    row("volume", """{"stream":"music","level":140}""").toString() to null,
    row("notice", """{"text":"En clase","buttons":[{"label":"Abrir Maps","does":"open","app":"com.google.android.apps.maps"},{"label":"Hecho","does":"done"}]}""").toString() to
      PhoneStep.Notice("p1", null, "En clase", listOf(NoticeButton("Abrir Maps", "com.google.android.apps.maps"), NoticeButton("Hecho", null))),
    row("notice", """{"title":"Coche"}""").toString() to null,
    row("ring", """{}""").toString() to PhoneStep.Ring("p1", null),
    row("ring", """{"label":"La pastilla"}""").toString() to PhoneStep.Ring("p1", "La pastilla"),
    row("speak", """{"text":"Buenos días","language":"es-ES"}""").toString() to PhoneStep.Speak("p1", "Buenos días", "es-ES"),
    row("restore", """{"setting":"dnd","to":"all","unless":"priority"}""").toString() to PhoneStep.Restore("p1", "dnd", JsonPrimitive("all"), JsonPrimitive("priority")),
    row("restore", """{"setting":"volume.ring","to":9,"unless":0}""").toString() to PhoneStep.Restore("p1", "volume.ring", JsonPrimitive(9), JsonPrimitive(0)),
    row("restore", """{"setting":"wifi","to":true,"unless":false}""").toString() to null,
    row("teleport", """{}""").toString() to null,
  )

  @Test
  fun `every action the server sends is read as the step it is, and nothing else`() {
    for ((body, step) in table) assertEquals(body, step, phoneStepOf(Json.parseToJsonElement(body)))
    assertNull(phoneStepOf(JsonPrimitive("x")))
  }

  @Test
  fun `a volume in percent is the same stream step the server works out`() {
    // The server's index_of: halves round up.
    assertEquals(listOf(0, 6, 8, 15, 15, 3), listOf(indexOf(0, 15), indexOf(40, 15), indexOf(50, 15), indexOf(100, 15), indexOf(140, 15), indexOf(10, 25)))
  }

  @Test
  fun `do not disturb and the ringer read as the server names them`() {
    assertEquals(listOf("all", "priority", "none", "alarms"), listOf(1, 2, 3, 4).map(::filterName))
    assertEquals(2, filterFor(true))
    assertEquals(1, filterFor(false))
    assertEquals(listOf("silent", "vibrate", "normal"), listOf(0, 1, 2).map(::ringerName))
    assertTrue(listOf("dnd", "ringer", "volume.alarm", "volume.music", "volume.ring", "volume.notification").all(::settingKnown))
    assertFalse(settingKnown("volume.tv") || settingKnown("wifi") || settingKnown("volume"))
  }

  @Test
  fun `a setting goes back only while it still reads what Medra set`() {
    assertTrue(stillAsSet(JsonPrimitive("priority"), JsonPrimitive("priority")))
    assertFalse(stillAsSet(JsonPrimitive("none"), JsonPrimitive("priority")))
    assertTrue(stillAsSet(JsonPrimitive(3), JsonPrimitive(3)))
    assertFalse(stillAsSet(JsonPrimitive(5), JsonPrimitive(3)))
    assertFalse(stillAsSet(JsonPrimitive("3"), JsonPrimitive(4)))
  }

  @Test
  fun `answers are in the server's shape`() {
    val ok = done(mapOf("value" to JsonPrimitive("priority"), "before" to JsonPrimitive("all")))
    assertTrue(ok["done"]!!.jsonPrimitive.boolean)
    assertEquals("all", ok["read"]!!.jsonObject["before"]!!.jsonPrimitive.content)
    val no = failed("notifications are off", mapOf("posted" to JsonPrimitive(false)))
    assertFalse(no["done"]!!.jsonPrimitive.boolean)
    assertEquals("notifications are off", no["why"]!!.jsonPrimitive.content)
    assertNull(failed("x")["read"])
  }

  @Test
  fun `the grants a phone step needs go by the server's names`() {
    assertEquals(listOf("dnd_access", "exact_alarms", "full_screen", "post_notifications", "battery_exempt"), stepGrants(true, true, true, true, true))
    assertEquals(listOf("full_screen"), stepGrants(false, false, true, false, false))
    assertEquals(emptyList<String>(), stepGrants(false, false, false, false, false))
  }

  @Test
  fun `an answer that could not go waits and goes once, the oldest dropped past the most`() {
    val a = JsonObject(mapOf("done" to JsonPrimitive(true)))
    var kept = keptAnswers(emptyMap(), "p1", a, 2)
    kept = keptAnswers(kept, "p2", a, 2)
    kept = keptAnswers(kept, "p3", a, 2)
    assertEquals(listOf("p2", "p3"), kept.keys.toList())
    assertEquals(listOf("p3"), keptAnswers(kept, "p2", null, 2).keys.toList())
  }
}
