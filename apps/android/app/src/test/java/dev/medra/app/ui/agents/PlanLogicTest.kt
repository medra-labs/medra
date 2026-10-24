package dev.medra.app.ui.agents

import dev.medra.app.data.Agent
import dev.medra.app.data.HomeEntitiesClient
import dev.medra.app.data.HomeEntity
import dev.medra.app.data.LastRun
import dev.medra.app.data.Plan
import dev.medra.app.data.PlanRow
import dev.medra.app.data.PlanValue
import dev.medra.app.data.Routine
import dev.medra.app.data.RoutineResult
import dev.medra.app.data.RoutinesClient
import dev.medra.app.data.Schedule
import dev.medra.app.data.StepRecord
import dev.medra.app.data.StepRun
import dev.medra.app.data.Wake
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
import java.time.LocalDate

/** The plan card's logic: a value changed in place becomes the routine's own update, read back, for every kind of row. */
class PlanLogicTest {
  private val sunrise = Json.parseToJsonElement("""{"kind":"call","tool":"net_send","args":{"url":"http://ha:8123/api/services/script/turn_on","method":"POST","body":{"entity_id":"script.sunrise"}},"seconds":null}""")
  private val wait = Json.parseToJsonElement("""{"kind":"wait","seconds":600,"tool":null}""")
  private val dim = Json.parseToJsonElement("""{"kind":"call","tool":"lamp","args":{"level":30}}""")

  private fun routine(proposed: Boolean = false) =
    Routine(
      "r1", "general", "Despertador", null, Schedule("weekdays", at = "07:00"), conversation = "w",
      steps = JsonArray(listOf(sunrise, wait)),
      fallback = JsonArray(listOf(dim)),
      prepare = JsonObject(mapOf("key" to JsonPrimitive("speech"))),
      proposed = proposed, paused = proposed,
    )

  private fun row(phase: String, index: Int, kind: String, vararg path: String, unit: String = "number", by: String = "fixed") =
    PlanRow(phase, index, kind, by, values = listOf(PlanValue(path.toList(), unit)))

  // Every kind of row, and the body it sends: the whole list with only that value changed, or the model turn's prepare.
  @Test
  fun `one function turns a value of every kind of row into the routine's update`() {
    val r = routine()
    val table = listOf(
      Triple(row("steps", 0, "call", "args", "body", "entity_id", unit = "entity"), JsonPrimitive("script.dawn") as JsonElement) { body: JsonObject ->
        assertEquals("script.dawn", body["steps"]!!.jsonArray[0].jsonObject["args"]!!.jsonObject["body"]!!.jsonObject["entity_id"]!!.jsonPrimitive.content)
        assertEquals("POST", body["steps"]!!.jsonArray[0].jsonObject["args"]!!.jsonObject["method"]!!.jsonPrimitive.content)
        assertEquals(wait, body["steps"]!!.jsonArray[1])
      },
      Triple(row("steps", 1, "wait", "seconds", unit = "seconds"), JsonPrimitive(300)) { body: JsonObject ->
        assertEquals(sunrise, body["steps"]!!.jsonArray[0])
        assertEquals("300", body["steps"]!!.jsonArray[1].jsonObject["seconds"]!!.jsonPrimitive.content)
      },
      Triple(row("fallback", 0, "call", "args", "level"), JsonPrimitive(40)) { body: JsonObject ->
        assertEquals(setOf("fallback"), body.keys)
        assertEquals("40", body["fallback"]!!.jsonArray[0].jsonObject["args"]!!.jsonObject["level"]!!.jsonPrimitive.content)
      },
      Triple(row("model", 0, "model", "prepare", "at_offset_min", unit = "minutes", by = "model"), JsonPrimitive(5)) { body: JsonObject ->
        assertEquals("speech", body["prepare"]!!.jsonObject["key"]!!.jsonPrimitive.content)
        assertEquals("5", body["prepare"]!!.jsonObject["at_offset_min"]!!.jsonPrimitive.content)
      },
    )
    for ((planRow, new, check) in table) {
      val body = valueBody(r, planRow, planRow.values[0], new)
      check(Json.parseToJsonElement(body!!).jsonObject)
    }
    assertNull("a step the phone does not have", valueBody(r, row("steps", 9, "call", "args", "x"), PlanValue(listOf("args", "x"), "number"), JsonPrimitive(1)))
  }

  @Test
  fun `the hour moves and keeps its kind of schedule`() {
    val body = Json.parseToJsonElement(hourBody(routine(), "06:45")!!).jsonObject
    assertEquals("weekdays", body["schedule"]!!.jsonObject["kind"]!!.jsonPrimitive.content)
    assertEquals("06:45", body["schedule"]!!.jsonObject["at"]!!.jsonPrimitive.content)
    assertNull(hourBody(routine().copy(schedule = Schedule("cron", cron = "0 7 * * *")), "06:45"))
  }

  @Test
  fun `numbers step, read back as numbers, and say their unit`() {
    assertTrue(sameValue(JsonPrimitive(120), JsonPrimitive(120.0)))
    assertFalse(sameValue(JsonPrimitive(120), JsonPrimitive(60)))
    assertEquals(JsonPrimitive(660L), stepped("seconds", 600.0, 1))
    assertEquals(JsonPrimitive(25L), stepped("seconds", 30.0, -1))
    assertEquals(JsonPrimitive(0L), stepped("minutes", 0.0, -1))
    assertEquals(Amount("10", AmountUnit.Minutes), amountOf("seconds", JsonPrimitive(600)))
    assertEquals(Amount("45", AmountUnit.Seconds), amountOf("seconds", JsonPrimitive(45)))
    assertEquals(Amount("30", AmountUnit.Minutes), amountOf("minutes", JsonPrimitive(30)))
  }

  @Test
  fun `the line after a run says when and which step failed`() {
    val today = LocalDate.of(2026, 10, 26)
    val ok = runLine(LastRun("s1", "2026-10-26T07:12:00+01:00", "done"), today)!!
    assertEquals(RunOutcome.Ok, ok.outcome)
    assertEquals(DayTime.Day.Today, ok.day!!.day)
    val bad = runLine(LastRun("s2", "2026-10-25T07:00:00+01:00", "failed", "Tele"), today)!!
    assertEquals(RunOutcome.Failed, bad.outcome)
    assertEquals("Tele", bad.failed)
    assertEquals(DayTime.Day.Yesterday, bad.day!!.day)
    assertNull(runLine(null, today))
    assertEquals(
      listOf(StepOutcome.Ok, StepOutcome.Failed, StepOutcome.Failed, StepOutcome.Skipped, StepOutcome.Running),
      listOf("done", "failed", "interrupted", "skipped", "running").map { stepOutcome(StepRecord(status = it)) },
    )
  }

  @Test
  fun `see what happened sends the run's log, one line per step`() {
    val run = StepRun("s1", steps = listOf(StepRecord(line = "Luz", status = "done", tries = 1), StepRecord(line = "Tele", status = "failed", tries = 3, error = "500")))
    val words = object : RunWords {
      override fun step(record: StepRecord, outcome: StepOutcome) = "${record.line}:$outcome:${record.tries}:${record.error}"
      override fun ask(name: String, steps: List<String>) = "$name\n" + steps.joinToString("\n")
    }
    assertEquals("Despertador\nLuz:Ok:1:null\nTele:Failed:3:500", runQuestion("Despertador", run, words))
  }

  @Test
  fun `the devices come by name, in either shape the server may send`() {
    assertEquals(listOf(HomeEntity("light.bedroom", "Luz del dormitorio")), HomeEntitiesClient.parse("""[{"entity_id":"light.bedroom","friendly_name":"Luz del dormitorio"}]"""))
    assertEquals(listOf(HomeEntity("tv", "tv")), HomeEntitiesClient.parse("""{"entities":[{"id":"tv"},{"name":"no id"}]}"""))
  }

  @Test
  fun `a routine with steps and no prompt is read and edited without asking for a prompt`() {
    val text = """[{"id":"r1","agent":"general","name":"Despertador","prompt":null,"schedule":{"kind":"day","at":"07:00"},"conversation":"w","steps":[{"kind":"wait","seconds":5}],"proposed":true,"paused":true,
      "plan":{"rows":[{"phase":"steps","index":0,"kind":"wait","by":"fixed","describe":"5 s","values":[{"path":["seconds"],"unit":"seconds","value":5}]}],"changes":[],"reads":[]},
      "last_run":{"id":"s1","at":"2026-10-26T07:00:00+01:00","state":"done","failed":null}}]"""
    val r = RoutinesClient.routines(text).single()
    assertTrue(r.proposed)
    assertEquals(1, r.plan!!.rows.size)
    assertEquals(listOf<DraftProblem>(), RoutineDraft.of(r).problems())
  }
}

/** The plan card's changes against a stand-in of the server: done only once the server keeps what was sent. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanViewModelTest {
  private class Server(var keeps: (String) -> Routine?) : RoutinesApi {
    var routine = Routine(
      "r1", "general", "Despertador", null, Schedule("day", at = "07:00"), conversation = "w",
      steps = JsonArray(listOf(Json.parseToJsonElement("""{"kind":"wait","seconds":600}"""))),
      proposed = true, paused = true,
      plan = Plan(listOf(PlanRow("steps", 0, "wait", values = listOf(PlanValue(listOf("seconds"), "seconds", JsonPrimitive(600)))))),
    )
    val bodies = ArrayList<String>()

    override suspend fun list(agent: String) = listOf(routine)
    override suspend fun create(agent: String, body: String) = RoutineResult.Unreachable
    override suspend fun update(agent: String, id: String, body: String): RoutineResult {
      bodies += body
      keeps(body)?.let { routine = it }
      return RoutineResult.Saved(routine)
    }
    override suspend fun delete(agent: String, id: String) = true
    override suspend fun wake(agent: String, id: String) = true
    override suspend fun log(agent: String?): List<Wake> = emptyList()
    override suspend fun agent(id: String) = Agent(id, "Medra", "sparkles", "")
  }

  @org.junit.Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @org.junit.After fun tearDown() = Dispatchers.resetMain()

  @Test
  fun `a value is done only when the server reads back what was sent, and activar turns it on`() = runTest {
    lateinit var server: Server
    server = Server { body ->
      when {
        "\"seconds\":300" in body -> server.routine.copy(plan = Plan(listOf(PlanRow("steps", 0, "wait", values = listOf(PlanValue(listOf("seconds"), "seconds", JsonPrimitive(300)))))))
        "\"proposed\":false" in body -> server.routine.copy(proposed = false, paused = false)
        else -> null // the server keeps what it had
      }
    }
    val vm = RoutinesViewModel("general", server)
    advanceUntilIdle()
    val row = server.routine.plan!!.rows[0]
    assertTrue(vm.setValue("r1", row, row.values[0], JsonPrimitive(300)).await())
    assertEquals(JsonPrimitive(300), valueAt(vm.state.value.routines!!.single(), "steps", 0, listOf("seconds")))
    // A change the server did not keep is not shown as done.
    assertFalse(vm.setValue("r1", row, row.values[0], JsonPrimitive(900)).await())
    assertFalse(vm.setHour("r1", "06:30").await())
    assertTrue(vm.activate("r1").await())
    assertEquals(ACTIVATE, server.bodies.last())
    assertFalse(vm.state.value.routines!!.single().proposed)
  }
}
