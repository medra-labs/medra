package dev.medra.app.routines

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The routines the phone runs by itself (PhonePlan.kt), against the server's plan (wake/phone_plan.py) and its rules. */
class PhonePlanTest {
  private val json = Json { ignoreUnknownKeys = true }

  // A plan as the server makes it (tests/test_phone_plan.py's shapes): a held Wi-Fi routine with a day check and "Al
  // terminar", and a daily 21:00 routine that reads the time and says it.
  private val served = """
    {"zone": "Europe/Madrid", "offset_minutes": 60, "from": 1792969200, "until": 1793228400,
     "days": {"2026-10-26": {"kind": "workday", "weekday": 1}, "2026-10-27": {"kind": "holiday", "weekday": 2}, "2026-10-28": null},
     "text": false, "text_max": 1000,
     "routines": [
      {"id": "clase", "agent": "general", "name": "Clase", "version": "v1",
       "when": [{"index": 0, "where": "phone", "kind": "phone", "match": {"wifi": "Instituto"}, "while": true}],
       "only_if": {"all": [{"fact": "day", "field": "kind", "op": "eq", "value": "workday", "args": {}}]},
       "steps": [{"kind": "phone", "action": "dnd", "args": {"on": true}, "line": "No molestar: activado", "on_fail": "fallback", "retries": 0, "backoff_s": 5.0},
                 {"kind": "phone", "action": "notice", "args": {"text": "En {{trigger.wifi}}"}, "line": "Aviso", "on_fail": "fallback", "retries": 0, "backoff_s": 5.0}],
       "fallback": [], "restore": true, "quiet_hours": null, "catch_up_minutes": 30.0, "cooldown_seconds": 60.0, "event_max_age_minutes": 60.0, "until": null, "ran_on": null, "slots": []},
      {"id": "pastilla", "agent": "general", "name": "Pastilla", "version": "v2",
       "when": [{"index": 0, "where": "time", "kind": "time", "schedule": {"kind": "day", "at": "21:00"}}],
       "only_if": null,
       "steps": [{"kind": "read", "fact": "time", "keep": "ahora", "line": "Lee la hora", "on_fail": "fallback", "retries": 0, "backoff_s": 5.0},
                 {"kind": "wait", "seconds": 2.0, "line": "2 s", "on_fail": "fallback", "retries": 0, "backoff_s": 5.0},
                 {"kind": "phone", "action": "speak", "args": {"text": "Son las {{read.ahora.now}}"}, "line": "Di", "on_fail": "fallback", "retries": 0, "backoff_s": 5.0}],
       "fallback": [], "restore": false, "quiet_hours": "22:00-07:00", "catch_up_minutes": 30.0, "cooldown_seconds": 60.0, "event_max_age_minutes": 60.0, "until": "2026-10-27", "ran_on": "2026-10-26",
       "slots": [{"at": 1793044800, "slot": "2026-10-26T21:00+01:00", "trigger": 0, "once": false, "missed": 0, "detail": {"slot": "21:00"}, "by": "time"},
                 {"at": 1793131200, "slot": "2026-10-27T21:00+01:00", "trigger": 0, "once": false, "missed": 0, "detail": {"slot": "21:00"}, "by": "time"}]}
     ],
     "version": "p1"}
  """.trimIndent()

  private val plan = json.decodeFromString(Plan.serializer(), served)
  private val clase = plan.routines[0]
  private val pastilla = plan.routines[1]

  @Test
  fun `the server's plan reads as it was made`() {
    assertEquals(ZoneId.of("Europe/Madrid"), zoneOf(plan))
    assertEquals(listOf("clase", "pastilla"), plan.routines.map { it.id })
    assertTrue(clase.restore && clase.triggers[0].flag("while"))
    assertEquals("22:00-07:00", pastilla.quietHours)
    assertEquals(JsonNull, plan.days["2026-10-28"])
    assertEquals(ZoneId.of("UTC").normalized(), zoneOf(Plan(offsetMinutes = 0)).normalized())
  }

  @Test
  fun `a slot runs once, the latest one come, within its catch-up window`() {
    val first = 1793044800L
    assertEquals(emptyList<Any>(), dueSlots(plan, first - 1, emptySet()))
    assertEquals(listOf("pastilla" to first), dueSlots(plan, first + 60, emptySet()).map { it.first.id to it.second.at })
    // Already run: never again.
    assertEquals(emptyList<Any>(), dueSlots(plan, first + 60, setOf("pastilla@$first")))
    // Past its 30 minutes: skipped, as the server skips it.
    assertEquals(emptyList<Any>(), dueSlots(plan, first + 31 * 60, emptySet()))
    // Two come while the phone was off: the latest runs once, the other counted as missed.
    val second = 1793131200L
    val both = dueSlots(plan, second + 60, emptySet()).single()
    assertEquals(second to 1, both.second.at to both.second.missed)
    assertEquals(first, nextSlotAt(plan, first - 100, emptySet()))
    assertEquals(second, nextSlotAt(plan, first, emptySet()))
    assertNull(nextSlotAt(plan, second, emptySet()))
    assertEquals(setOf("pastilla@$first"), keptDone(plan, setOf("pastilla@$first", "gone@1")))
  }

  private fun trigger(text: String) = Json.parseToJsonElement(text).jsonObject

  // Every kind the phone hears against the triggers that wait for it: the phone's copy of the server's `fits` table.
  private val ways: List<Triple<String, Heard, Way?>> = listOf(
    Triple("""{"kind":"place","place_id":"p1","match":{"place":"Gimnasio"}}""", Heard.Place("p1", true), Way.Start),
    Triple("""{"kind":"place","place_id":"p1","match":{"place":"Gimnasio"}}""", Heard.Place("p1", false), null),
    Triple("""{"kind":"place","place_id":"p1","match":{"place":"Gimnasio"},"edge":"leave"}""", Heard.Place("p1", false), Way.Start),
    Triple("""{"kind":"place","place_id":"p1","match":{"place":"Gimnasio"},"while":true}""", Heard.Place("p1", false), Way.End),
    Triple("""{"kind":"place","place_id":"p1","match":{"place":"Gimnasio"}}""", Heard.Place("p2", true), null),
    Triple("""{"kind":"place","place_id":null,"match":{"place":"Nowhere"}}""", Heard.Place("p2", true), null),
    Triple("""{"kind":"phone","match":{"state":"charging"}}""", Heard.Charging(true), Way.Start),
    Triple("""{"kind":"phone","match":{"state":"charging"}}""", Heard.Charging(false), null),
    Triple("""{"kind":"phone","match":{"state":"charging"},"edge":"end"}""", Heard.Charging(false), Way.Start),
    Triple("""{"kind":"phone","match":{"state":"charging"},"while":true}""", Heard.Charging(false), Way.End),
    Triple("""{"kind":"phone","match":{"state":"unlock"}}""", Heard.Unlock, Way.Start),
    Triple("""{"kind":"phone","match":{"state":"charging"}}""", Heard.Unlock, null),
    Triple("""{"kind":"phone","match":{"wifi":"Casa"}}""", Heard.Wifi("casa", true), Way.Start),
    Triple("""{"kind":"phone","match":{"wifi":"Casa"},"while":true}""", Heard.Wifi("Casa", false), Way.End),
    Triple("""{"kind":"phone","match":{"wifi":"Casa"}}""", Heard.Wifi("Bar", true), null),
    Triple("""{"kind":"phone","match":{"wifi":"Casa"}}""", Heard.Bluetooth("Casa", true), null),
    Triple("""{"kind":"phone","match":{"bluetooth":"Coche"}}""", Heard.Bluetooth("Coche", true), Way.Start),
    Triple("""{"kind":"phone","match":{"bluetooth":"Coche"},"edge":"end"}""", Heard.Bluetooth("Coche", false), Way.Start),
    Triple("""{"kind":"notification","match":{"app":"Renfe"}}""", Heard.Notice("com.renfe.app", "Renfe"), Way.Start),
    Triple("""{"kind":"notification","match":{"app":"com.renfe.app","contains":"retraso"}}""", Heard.Notice("com.renfe.app", "Renfe", "Tren", "Lleva RETRASO"), Way.Start),
    Triple("""{"kind":"notification","match":{"app":"Renfe","contains":"retraso"}}""", Heard.Notice("com.renfe.app", "Renfe", "Tren", "Buen viaje"), null),
    Triple("""{"kind":"notification","match":{"app":"Renfe"}}""", Heard.Notice("org.telegram", "Telegram"), null),
    Triple("""{"kind":"place","place_id":"p1","match":{"place":"Gimnasio"}}""", Heard.Charging(true), null),
  )

  @Test
  fun `every kind heard fits only the triggers that wait for it`() {
    val kinds = ways.map { it.second::class }.toSet()
    assertEquals(setOf(Heard.Place::class, Heard.Charging::class, Heard.Unlock::class, Heard.Wifi::class, Heard.Bluetooth::class, Heard.Notice::class), kinds)
    for ((t, heard, way) in ways) assertEquals("$t / $heard", way, wayOf(trigger(t), heard))
  }

  @Test
  fun `what a change gives a step and how the log names it`() {
    val place = trigger("""{"kind":"place","place_id":"p1","place_name":"Gimnasio"}""")
    assertEquals(mapOf("place" to "Gimnasio", "edge" to "arrive"), detailOf(Heard.Place("p1", true), place, 10))
    assertEquals("place.leave", eventOf(Heard.Place("p1", false)))
    assertEquals(mapOf("app" to "a", "label" to "A", "text" to "Lleva"), detailOf(Heard.Notice("a", "A", null, "Lleva retraso"), place, 5))
    assertEquals("phone_notification.text", eventOf(Heard.Notice("a", "A", null, "x")))
    assertEquals("phone.end", eventOf(Heard.Bluetooth("Coche", false)))
    assertEquals("phone.start", eventOf(Heard.Unlock))
  }

  private fun p(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is String -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    is List<*> -> JsonArray(value.map { p(it) })
    else -> error("no")
  }

  // Every operator, as the server's guard_holds reads it.
  private val ops = listOf(
    Triple(p("workday"), "eq", p("Workday")) to true,
    Triple(p(3), "eq", p("3")) to true,
    Triple(p("holiday"), "ne", p("workday")) to true,
    Triple(p("weekend"), "in", p(listOf("weekend", "holiday"))) to true,
    Triple(p("workday"), "in", p(listOf("weekend", "holiday"))) to false,
    Triple(p(listOf("ana", "luis")), "has", p("Luis")) to true,
    Triple(p("ana"), "has", p("ana")) to false,
    Triple(p("08:30"), "gte", p("08:00")) to true,
    Triple(p(5), "lte", p(4)) to false,
    Triple(p("23:30"), "between", p(listOf("22:00", "07:00"))) to true,
    Triple(p("12:00"), "between", p(listOf("22:00", "07:00"))) to false,
    Triple(p("12:00"), "between", p(listOf("09:00", "14:00"))) to true,
    Triple(p(true), "eq", p(true)) to true,
    Triple(p(true), "gte", p(1)) to false,
    Triple(p("x"), "teleport", p("x")) to false,
  )

  @Test
  fun `every operator compares as the server does`() {
    assertEquals(setOf("eq", "ne", "in", "has", "gte", "lte", "between", "teleport"), ops.map { it.first.second }.toSet())
    for ((case, holds) in ops) assertEquals(case.toString(), holds, guardHolds(case.first, case.second, case.third))
  }

  private val monday = FactContext(plan.days, LocalDate.parse("2026-10-26"), LocalTime.of(21, 5), ranToday = false)

  @Test
  fun `the phone reads only its own facts, and does not guess one it cannot`() {
    assertEquals("workday", factOf("day", null, monday)!!["kind"]!!.jsonPrimitive.content)
    assertEquals("holiday", factOf("day", trigger("""{"day":"tomorrow"}"""), monday)!!["kind"]!!.jsonPrimitive.content)
    assertNull(factOf("day", null, monday.copy(today = LocalDate.parse("2026-10-28"))))
    assertNull(factOf("day", null, monday.copy(today = LocalDate.parse("2026-11-28"))))
    assertEquals(JsonPrimitive("21:05"), factOf("time", null, monday)!!["now"])
    assertEquals(JsonPrimitive(false), factOf("ran", null, monday)!!["today"])
    assertNull(factOf("weather", null, monday))
    assertTrue(ranToday(pastilla, LocalDate.parse("2026-10-26"), emptySet()))
    assertTrue(ranToday(clase, LocalDate.parse("2026-10-27"), setOf("2026-10-27")))
    assertFalse(ranToday(clase, LocalDate.parse("2026-10-27"), setOf("2026-10-26")))
    assertFalse(pastUntil(pastilla, LocalDate.parse("2026-10-27")))
    assertTrue(pastUntil(pastilla, LocalDate.parse("2026-10-28")))
  }

  @Test
  fun `checks hold, hold back or are unknown by the same rule as the server`() {
    val read = { f: String, a: JsonObject? -> factOf(f, a, monday) }
    assertEquals("holds", evaluate(clase.onlyIf, read).state)
    assertEquals("held", evaluate(clase.onlyIf) { f, a -> factOf(f, a, monday.copy(today = LocalDate.parse("2026-10-27"))) }.state)
    val unknown = evaluate(clase.onlyIf) { f, a -> factOf(f, a, monday.copy(today = LocalDate.parse("2026-10-28"))) }
    assertEquals("unknown" to listOf("day"), unknown.state to unknown.unknown)
    // With all, one that does not hold is enough, whatever could not be read; with any, one that holds is.
    val dayUnknownTimeLate = trigger("""{"all":[{"fact":"day","field":"kind","op":"eq","value":"workday"},{"fact":"time","field":"now","op":"lte","value":"20:00"}]}""")
    assertEquals("held", evaluate(dayUnknownTimeLate) { f, a -> factOf(f, a, monday.copy(today = LocalDate.parse("2026-10-28"))) }.state)
    val any = trigger("""{"any":[{"fact":"day","field":"kind","op":"eq","value":"holiday"},{"fact":"ran","field":"today","op":"eq","value":false}]}""")
    assertEquals("holds", evaluate(any, read).state)
    assertEquals("held", evaluate(any) { f, a -> factOf(f, a, monday.copy(ranToday = true)) }.state)
    assertEquals("holds", evaluate(null, read).state)
  }

  @Test
  fun `quiet hours may cross midnight`() {
    assertTrue(inQuiet(LocalTime.of(23, 0), "22:00-07:00"))
    assertTrue(inQuiet(LocalTime.of(6, 59), "22:00-07:00"))
    assertFalse(inQuiet(LocalTime.of(7, 0), "22:00-07:00"))
    assertTrue(inQuiet(LocalTime.of(13, 0), "13:00-15:00"))
    assertFalse(inQuiet(LocalTime.of(13, 0), null) || inQuiet(LocalTime.of(13, 0), "13:00-13:00") || inQuiet(LocalTime.of(13, 0), "x"))
  }

  @Test
  fun `a step's texts are filled from the trigger and the reads, and a value not there takes its default`() {
    val values = valuesOf(mapOf("wifi" to "Instituto"), mapOf("ahora" to mapOf("now" to JsonPrimitive("21:05")), "hoy" to mapOf("weekday" to JsonPrimitive(1), "kind" to JsonNull)))
    assertEquals("En Instituto a las 21:05, día 1", fill("En {{trigger.wifi}} a las {{read.ahora.now}}, día {{ read.hoy.weekday }}", "21:00", values))
    assertEquals("A las 21:00: -", fill("A las {{wake.time}}: {{read.hoy.kind}}", "21:00", values, "-"))
    assertEquals("{{prepared.x}}", fill("{{prepared.x}}", "21:00", values))
    assertEquals("true / 2.5", "${shownValue(JsonPrimitive(true))} / ${shownValue(JsonPrimitive(2.5))}")
    assertEquals(PhoneStep.Notice("s1", null, "En Instituto", emptyList()), phoneStepFrom(clase.steps[1], "s1", "21:00", values))
    assertEquals(PhoneStep.Dnd("s0", true), phoneStepFrom(clase.steps[0], "s0", "21:00", values))
    assertNull(phoneStepFrom(trigger("""{"kind":"phone","action":"teleport","args":{}}"""), "x", "21:00", values))
  }

  private fun answer(read: String, done: Boolean = true) = Json.parseToJsonElement("""{"done":$done,"read":$read}""").jsonObject

  @Test
  fun `a step is done only when what was read back is what it asked for`() {
    val table: List<Triple<PhoneStep, JsonObject, Boolean>> = listOf(
      Triple(PhoneStep.Dnd("a", true), answer("""{"value":"priority","before":"all"}"""), true),
      Triple(PhoneStep.Dnd("a", true), answer("""{"value":"all","before":"all"}"""), false),
      Triple(PhoneStep.Dnd("a", false), answer("""{"value":"all"}"""), true),
      Triple(PhoneStep.Ringer("a", "vibrate"), answer("""{"value":"vibrate"}"""), true),
      Triple(PhoneStep.Ringer("a", "silent"), answer("""{"value":"vibrate"}"""), false),
      Triple(PhoneStep.Volume("a", "alarm", 40), answer("""{"value":6,"max":15}"""), true),
      Triple(PhoneStep.Volume("a", "alarm", 40), answer("""{"value":7,"max":15}"""), false),
      Triple(PhoneStep.Notice("a", null, "x", emptyList()), answer("""{"posted":true}"""), true),
      Triple(PhoneStep.Ring("a", null), answer("""{"ringing":false}"""), false),
      Triple(PhoneStep.Speak("a", "x", null), answer("""{"spoken":true}"""), true),
      Triple(PhoneStep.Speak("a", "x", null), answer("""{"spoken":true}""", done = false), false),
      Triple(PhoneStep.Restore("a", "dnd", JsonPrimitive("all"), JsonPrimitive("priority")), answer("""{"value":"all"}"""), true),
      Triple(PhoneStep.Restore("a", "dnd", JsonPrimitive("all"), JsonPrimitive("priority")), answer("""{"value":"none","left":true}"""), true),
      Triple(PhoneStep.Restore("a", "dnd", JsonPrimitive("all"), JsonPrimitive("priority")), answer("""{"value":"none"}"""), false),
    )
    assertEquals(7, table.map { it.first::class }.toSet().size)
    for ((step, got, ok) in table) assertEquals("$step $got", ok, asAsked(step, got))
  }

  @Test
  fun `back as it was, by one rule for every setting`() {
    val all = JsonPrimitive("all")
    val priority = JsonPrimitive("priority")
    var holds = hold(emptyMap(), "dnd", "clase", all, priority)
    holds = hold(holds, "dnd", "cine", priority, priority)
    holds = hold(holds, "volume.ring", "clase", JsonPrimitive(9), JsonPrimitive(0))
    // Two routines hold Do not disturb: it goes back when the last ends, to what it was before the first.
    assertEquals(all, holds.getValue("dnd").before)
    val (left, back) = restorePlan(holds, "clase")
    assertEquals(listOf(RestoreItem("volume.ring", JsonPrimitive(9), JsonPrimitive(0))), back)
    assertEquals(listOf("cine"), left.getValue("dnd").holders)
    val (none, last) = restorePlan(left, "cine")
    assertEquals(listOf(RestoreItem("dnd", all, priority)), last)
    assertTrue(none.isEmpty())
    assertEquals(listOf("dnd", "ringer", "volume.music", null), listOf(PhoneStep.Dnd("a", true), PhoneStep.Ringer("a", "normal"), PhoneStep.Volume("a", "music", 1), PhoneStep.Speak("a", "x", null)).map(::settingOf))
  }

  @Test
  fun `a run goes back in the server's shape, a notification's words only when text may go`() {
    val heard = Heard.Notice("com.renfe.app", "Renfe", "Tren", "Retraso")
    val t = heardTrigger(heard, detailOf(heard, trigger("""{"kind":"notification"}"""), 100))
    val checked = Checked("holds", listOf("day"), listOf("time"), emptyList())
    val body = runReport("f1", clase, 1793044800_000, 1793044803_000, t, "done", steps = listOf(RanStep("No molestar: activado", "done"), RanStep("Aviso", "failed", "off")), checked = checked, zone = ZoneId.of("Europe/Madrid"))
    assertEquals("2026-10-26T21:00+01:00", body["at"]!!.jsonPrimitive.content)
    assertEquals(setOf("app", "label"), body["trigger"]!!.jsonObject["detail"]!!.jsonObject.keys)
    assertEquals("phone_notification.text", body["trigger"]!!.jsonObject["event"]!!.jsonPrimitive.content)
    assertEquals(listOf("done", "failed"), body["steps"]!!.jsonArray.map { it.jsonObject["status"]!!.jsonPrimitive.content })
    assertEquals(JsonArray(listOf(JsonPrimitive("day"))), body["unknown"])
    val open = runReport("f1", clase, 0, null, t, "done", textAllowed = true)
    assertEquals("Retraso", open["trigger"]!!.jsonObject["detail"]!!.jsonObject["text"]!!.jsonPrimitive.content)
    val slot = slotTrigger(pastilla.slots[0].copy(missed = 1))
    assertEquals("""{"kind":"time","slot":"2026-10-26T21:00+01:00","missed":1,"detail":{"slot":"21:00"}}""", slot.toString())
  }

  @Test
  fun `the plan is read in the phone's language`() = org.junit.Assert.assertEquals("/routines/phone-plan?lang=es", phonePlanPath("es"))
}
