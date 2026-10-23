package dev.medra.app.ui.agents

import dev.medra.app.data.EventRule
import dev.medra.app.data.Routine
import dev.medra.app.data.RoutinesClient
import dev.medra.app.data.Schedule
import dev.medra.app.data.Trigger
import dev.medra.app.data.Wake
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Editing a routine: every form of schedule goes to the server and back unchanged, a draft says what it lacks, and the home's block picks what to show. */
class RoutinesLogicTest {
  private fun routine(schedule: Schedule?, events: List<EventRule> = emptyList()) =
    Routine("r1", "general", "Morning", "Look at my notes.", schedule, events, conversation = "w_general_r1")

  @Test
  fun `every form of a schedule comes back from the server as the draft that made it`() {
    val forms = listOf(
      Schedule("day", at = "08:00") to RoutineDraft(name = "Morning", prompt = "Look at my notes.", whenKind = WhenKind.Day, at = "08:00"),
      Schedule("weekdays", at = "07:30") to RoutineDraft(name = "Morning", prompt = "Look at my notes.", whenKind = WhenKind.Weekdays, at = "07:30"),
      Schedule("hours", every = 3, start = "09:00", end = "18:00") to RoutineDraft(name = "Morning", prompt = "Look at my notes.", whenKind = WhenKind.Hours, every = 3, start = "09:00", end = "18:00"),
      Schedule("cron", cron = "*/15 9-17 * * 1-5") to RoutineDraft(name = "Morning", prompt = "Look at my notes.", whenKind = WhenKind.Cron, cron = "*/15 9-17 * * 1-5"),
      null to RoutineDraft(name = "Morning", prompt = "Look at my notes.", whenKind = WhenKind.None, events = mapOf(WakeEvent.NoteWritten to "")),
    )
    for ((schedule, draft) in forms) {
      val events = if (schedule == null) listOf(EventRule("note_written")) else emptyList()
      val made = RoutineDraft.of(routine(schedule, events))
      assertEquals(schedule.toString(), draft, made)
      assertEquals(schedule, made.schedule())
    }
  }

  @Test
  fun `events and what narrows them go to the server as rules, in a fixed order`() {
    val draft = RoutineDraft(name = "Agua", prompt = "p", whenKind = WhenKind.None, events = mapOf(WakeEvent.LiveAppRefreshed to "", WakeEvent.AppEntry to " agua "))
    assertEquals(listOf(EventRule("app_entry", mapOf("app" to "agua")), EventRule("live_app_refreshed")), draft.rules())
    val again = RoutineDraft.of(routine(null, draft.rules()))
    assertEquals(mapOf(WakeEvent.AppEntry to "agua", WakeEvent.LiveAppRefreshed to ""), again.events)
  }

  @Test
  fun `a draft says what keeps it from being saved`() {
    val ok = RoutineDraft(name = "n", prompt = "p")
    val table = listOf(
      ok to emptyList(),
      ok.copy(name = " ") to listOf(DraftProblem.NoName),
      ok.copy(prompt = "") to listOf(DraftProblem.NoPrompt),
      ok.copy(whenKind = WhenKind.None) to listOf(DraftProblem.NothingWakes),
      ok.copy(whenKind = WhenKind.None, events = mapOf(WakeEvent.AppEntry to "")) to emptyList(),
      ok.copy(at = "8:00") to listOf(DraftProblem.BadTime),
      ok.copy(at = "24:00") to listOf(DraftProblem.BadTime),
      ok.copy(whenKind = WhenKind.Weekdays, at = "07:30") to emptyList(),
      ok.copy(whenKind = WhenKind.Hours, start = "20:00", end = "08:00") to listOf(DraftProblem.BadTime),
      ok.copy(whenKind = WhenKind.Hours, every = 0) to listOf(DraftProblem.BadEvery),
      ok.copy(whenKind = WhenKind.Cron, cron = "0 8 * *") to listOf(DraftProblem.BadCron),
      ok.copy(whenKind = WhenKind.Cron, cron = "0 8 * * 1-5") to emptyList(),
      RoutineDraft(whenKind = WhenKind.None) to listOf(DraftProblem.NoName, DraftProblem.NoPrompt, DraftProblem.NothingWakes),
    )
    for ((draft, problems) in table) assertEquals(draft.toString(), problems, draft.problems())
  }

  @Test
  fun `which kinds are choices and which are in Advanced is what the server says`() {
    val table = listOf(
      setOf("cron") to (listOf(WhenKind.None, WhenKind.Day, WhenKind.Weekdays, WhenKind.Hours) to listOf(WhenKind.Cron)),
      emptySet<String>() to (WhenKind.entries.toList() to emptyList()),
      setOf("cron", "hours") to (listOf(WhenKind.None, WhenKind.Day, WhenKind.Weekdays) to listOf(WhenKind.Hours, WhenKind.Cron)),
      setOf("weekly") to (WhenKind.entries.toList() to emptyList()), // a kind this phone does not know changes nothing
    )
    for ((advanced, expected) in table) {
      assertEquals("$advanced", expected.first, whenChoices(advanced))
      assertEquals("$advanced", expected.second, advancedChoices(advanced))
    }
    val rows = RoutinesClient.json.decodeFromString<List<dev.medra.app.data.ScheduleKind>>("""[{"kind":"day","fields":["at"],"advanced":false},{"kind":"cron","fields":["cron"],"advanced":true}]""")
    assertEquals(listOf("cron"), rows.filter { it.advanced }.map { it.kind })
  }

  @Test
  fun `cron is written in Advanced, not chosen, and writing or clearing it sets the schedule`() {
    val choices = whenChoices(setOf("cron"))
    val table = listOf(
      Triple(RoutineDraft(whenKind = WhenKind.Weekdays), "0 8 * * *", WhenKind.Cron),
      Triple(RoutineDraft(whenKind = WhenKind.Cron, cron = "0 8 * * *"), "", WhenKind.Day),
      Triple(RoutineDraft(whenKind = WhenKind.Cron, cron = "0 8 * * *"), "  ", WhenKind.Day),
      Triple(RoutineDraft(whenKind = WhenKind.Hours), "", WhenKind.Hours),
      Triple(RoutineDraft(whenKind = WhenKind.None), "", WhenKind.None),
    )
    for ((draft, text, kind) in table) {
      val after = draft.withCron(text, choices)
      assertEquals("$draft + '$text'", kind, after.whenKind)
      assertEquals(text, after.cron)
    }
  }

  @Test
  fun `the body holds only the schedule chosen, and null when events alone wake it`() {
    val hours = Json.parseToJsonElement(RoutineDraft(name = " Agua ", prompt = "p", whenKind = WhenKind.Hours, every = 2).body()).jsonObject
    assertEquals("Agua", hours["name"]!!.jsonPrimitive.content)
    assertEquals(setOf("kind", "every", "start", "end"), hours["schedule"]!!.jsonObject.keys)
    assertEquals(0, hours["events"]!!.jsonArray.size)
    val events = Json.parseToJsonElement(RoutineDraft(name = "n", prompt = "p", whenKind = WhenKind.None, events = mapOf(WakeEvent.NoteWritten to "Compra")).body()).jsonObject
    assertEquals(JsonNull, events["schedule"])
    assertEquals("""[{"kind":"note_written","match":{"note":"Compra"}}]""", events["events"].toString())
    assertEquals("""{"paused":true}""", pauseBody(true))
  }

  @Test
  fun `a moment is said against today`() {
    val today = LocalDate.of(2026, 10, 19)
    assertEquals(DayTime(DayTime.Day.Today, today, "08:05"), dayTime("2026-10-19T08:05:12+02:00", today))
    assertEquals(DayTime.Day.Yesterday, dayTime("2026-10-18T23:00+02:00", today)!!.day)
    assertEquals(DayTime(DayTime.Day.Tomorrow, today.plusDays(1), "08:00"), dayTime("2026-10-20T08:00+02:00", today))
    assertEquals(DayTime.Day.Other, dayTime("2026-11-06T08:00+01:00", today)!!.day)
    assertEquals(null, dayTime("not a time", today))
  }

  @Test
  fun `the server's routines and log are read whole`() {
    val routines = RoutinesClient.routines(
      """[{"id":"r1","agent":"general","name":"Mañana","prompt":"p","schedule":{"kind":"weekdays","at":"08:00","every":null,"start":null,"end":null,"cron":null},
         "events":[{"kind":"app_entry","match":{"app":"agua"}}],"paused":false,"conversation":"w_general_r1","created":"2026-10-19T07:00:00+02:00",
         "cron":"0 8 * * 1-5","next":"2026-10-20T08:00+02:00","last":null}]""",
    )
    assertEquals(Schedule("weekdays", at = "08:00"), routines.single().schedule)
    assertEquals("2026-10-20T08:00+02:00", routines.single().next)
    val wakes = RoutinesClient.wakes(
      """[{"id":"k1","agent":"general","routine":"r1","name":"Mañana","trigger":{"kind":"event","event":"app_entry","detail":{"app":"agua"}},
         "at":"2026-10-19T08:00:03+02:00","conversation":"w_general_r1","outcome":"waiting","question":"Saving to a note","run":"r9","did":[],
         "agent_name":"Medra","agent_icon":"sparkles"}]""",
    )
    assertTrue(wakes.single().waiting)
    assertEquals(mapOf("app" to "agua"), wakes.single().trigger.detail)
    assertEquals("sparkles", wakes.single().agentIcon)
  }
}
