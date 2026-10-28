package dev.medra.app.ui.agents

import dev.medra.app.data.HomeEntity
import dev.medra.app.data.IdeaSlot
import dev.medra.app.data.RoutineIdea
import dev.medra.app.data.RoutineIdeas
import dev.medra.app.data.RoutineResult
import dev.medra.app.data.RoutinesClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The typed slots of a template, over the whole table of types: what each keeps and refuses, as the server does. */
class SlotLogicTest {
  private fun slot(type: String, domain: List<String> = emptyList(), min: Int? = null, max: Int? = null, maxChars: Int? = null, optional: Boolean = false) =
    IdeaSlot("s", type, domain = domain, min = min, max = max, maxChars = maxChars, optional = optional)

  private fun p(v: Any): JsonElement = when (v) {
    is String -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    else -> error("no")
  }

  // The same table as services/tests/test_templates.py: a spec, values it keeps, values it refuses.
  private val table: Map<String, Triple<IdeaSlot, List<Any>, List<Any>>> = mapOf(
    "device" to Triple(slot("device", domain = listOf("light")), listOf("light.bedroom"), listOf("switch.plug", "bedroom", "light.", 3, "light.Bedroom")),
    "place" to Triple(slot("place"), listOf("Gimnasio", "  Casa "), listOf("x".repeat(81), "Casa\nB", "{{trigger.place}}")),
    "app" to Triple(slot("app"), listOf("com.google.android.apps.maps", "org.example.app"), listOf("maps", "com.", 4, "com.{{x}}.app")),
    "contact" to Triple(slot("contact"), listOf("Laura", "laura@example.com"), listOf("a\nb", "x".repeat(201), "\${other}")),
    "calendar" to Triple(slot("calendar"), listOf("Clases"), listOf("x".repeat(81))),
    "wifi" to Triple(slot("wifi"), listOf("Casa"), listOf("x".repeat(33))),
    "bluetooth" to Triple(slot("bluetooth"), listOf("Coche"), listOf("x".repeat(81))),
    "time" to Triple(slot("time"), listOf("07:00", "23:59"), listOf("7:00", "24:00", 700)),
    "minutes" to Triple(slot("minutes", min = 1, max = 120), listOf(1, 30, 120), listOf(0, 121, "30", true, 1.5)),
    "filled_app" to Triple(slot("filled_app"), listOf("home:day", "new:Tu semana", "tu-dia"), listOf("", "a\nb", 3)),
    "text" to Triple(slot("text", maxChars = 10), listOf("Hola", "{{read.x}}"), listOf("x".repeat(11), "\${name}", 3)),
  )

  @Test
  fun `every slot type keeps and refuses what the server does`() {
    assertEquals(SlotKind.entries.map { it.type }.toSet(), table.keys)
    table.forEach { (type, row) ->
      val (spec, good, bad) = row
      good.forEach { assertNull("$type keeps $it", slotProblem(spec, p(it))) }
      bad.forEach { assertTrue("$type refuses $it", slotProblem(spec, p(it)) != null) }
      // Nothing chosen is said apart from a mistake, and an optional slot may stay empty.
      assertEquals(SlotProblem.Missing, slotProblem(spec, null))
      assertEquals(SlotProblem.Missing, slotProblem(spec, JsonPrimitive("  ")))
      assertNull(slotProblem(spec.copy(optional = true), null))
    }
    assertEquals(SlotProblem.Unknown, slotProblem(slot("magic"), JsonPrimitive("x")))
    assertEquals(SlotProblem.OutOfRange, slotProblem(slot("minutes", min = 1, max = 120), JsonPrimitive(121)))
  }

  @Test
  fun `a place is one of the person's when Medra knows some`() {
    assertNull(slotProblem(slot("place"), JsonPrimitive("gimnasio"), listOf("Gimnasio")))
    assertEquals(SlotProblem.NotListed, slotProblem(slot("place"), JsonPrimitive("Playa"), listOf("Gimnasio")))
    assertNull(slotProblem(slot("place"), JsonPrimitive("Playa"), emptyList()))
  }

  @Test
  fun `a device slot offers only its kinds, by what they measure`() {
    val all = listOf(HomeEntity("light.bedroom", "Luz"), HomeEntity("sensor.h", "Humedad", "humidity"), HomeEntity("sensor.t", "Temperatura", "temperature"), HomeEntity("switch.plug", "Enchufe"))
    assertEquals(listOf("light.bedroom"), devicesFor(slot("device", domain = listOf("light")), all).map { it.id })
    assertEquals(listOf("sensor.h"), devicesFor(IdeaSlot("s", "device", domain = listOf("sensor"), deviceClass = "humidity"), all).map { it.id })
  }

  @Test
  fun `a time with no default starts at the time its stepper shows, so it is not asked for again`() {
    val idea = RoutineIdea(id = "app_at_time", name = "App", slots = listOf(IdeaSlot("time", "time"), IdeaSlot("app", "app")))
    val start = startValues(idea)
    assertEquals(JsonPrimitive(SLOT_TIME_START), start["time"])
    assertEquals(setOf("app"), slotProblems(idea, start).keys)
  }

  @Test
  fun `minutes move by taps inside their range`() {
    val s = slot("minutes", min = 5, max = 120)
    assertEquals(10, minutesStepped(s, 5, 1))
    assertEquals(5, minutesStepped(s, 5, -1))
    assertEquals(120, minutesStepped(s, 118, 1))
    assertEquals(4, minutesStepped(slot("minutes", min = 1, max = 30), 3, 1))
  }

  /** `GET /routines/ideas` as the server gives it: one that works, one a step away, one set up elsewhere. */
  private val ideasJson = """
    {"ideas":[
      {"id":"pill_reminder","version":1,"name":"Recordatorio","about":"Cada día","state":"works",
       "slots":[{"name":"time","type":"time","label":"Hora","default":"09:00","optional":false,"picker":"clock"},
                {"name":"text","type":"text","label":"Aviso","default":"Hora de la pastilla.","optional":false,"picker":"text","max_chars":300}],
       "missing":[],"missing_said":[],"data":[{"token":"{{trigger.slot}}","title":"hora prevista","from":"trigger"}]},
      {"id":"class_quiet","version":1,"name":"Clase","state":"one_away","slots":[{"name":"calendar","type":"calendar","label":"Calendario","picker":"calendars"}],
       "missing":["dnd_access"],"missing_said":[{"need":"dnd_access","text":"Medra necesita acceso a No molestar","where":"android_dnd","fix":"Permítelo"}],
       "unlocks":{"where":"android_dnd","fix":"Permítelo","ideas":["class_quiet","call_quiet"],"count":2}},
      {"id":"despertador","name":"Despertar","opens":"alarm_clock","state":"more","needs":["alarm_clock"],"missing":["alarm_clock"],"missing_said":[]},
      {"id":"bad","version":1,"name":"Rota","state":"broken","error":"x"}
    ],"places":["Gimnasio"]}
  """.trimIndent()

  private fun readIdeas(): RoutineIdeas = RoutinesClient.json.decodeFromString(ideasJson)

  @Test
  fun `the ideas come in their groups, a broken one left out, and fill a draft's body`() {
    val read = readIdeas()
    val groups = ideaGroups(read.ideas)
    assertEquals(listOf("pill_reminder"), groups.works.map { it.id })
    assertEquals(listOf("class_quiet"), groups.oneAway.map { it.id })
    assertEquals(listOf("despertador"), groups.more.map { it.id })
    assertEquals(2, groups.oneAway.single().unlocks!!.count)
    assertFalse(madeHere(groups.more.single()))
    assertEquals(listOf("Gimnasio"), read.places)
    val pill = groups.works.single()
    assertTrue(madeHere(pill))
    val start = startValues(pill)
    assertEquals(JsonPrimitive("09:00"), start["time"])
    assertTrue(slotProblems(pill, start).isEmpty())
    val body = Json.parseToJsonElement(templateBody(pill, start + ("other" to JsonPrimitive("x")) + ("text" to JsonPrimitive("  ")))).jsonObject
    assertEquals("pill_reminder", body["template"]!!.jsonPrimitive.content)
    // Only the template's own slots, and nothing empty.
    assertEquals(setOf("time"), body["values"]!!.jsonObject.keys)
    assertEquals(mapOf("calendar" to SlotProblem.Missing), slotProblems(groups.oneAway.single(), startValues(groups.oneAway.single())))
  }

  @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @After fun tearDown() = Dispatchers.resetMain()

  @Test
  fun `an idea is saved as a paused draft only with every slot right`() = runTest {
    val sent = ArrayList<String>()
    val made = RoutinesClient.routines("""[{"id":"r9","agent":"general","name":"Recordatorio","conversation":"c","paused":true}]""").single()
    val api = object : IdeasApi {
      override suspend fun ideas() = readIdeas()
      override suspend fun fromTemplate(body: String): RoutineResult { sent += body; return RoutineResult.Saved(made) }
      override suspend fun calendars() = listOf("Clases")
    }
    val vm = RoutineIdeasViewModel(api)
    vm.load()
    advanceUntilIdle()
    vm.toggle("class_quiet")
    advanceUntilIdle()
    assertEquals(listOf("Clases"), vm.state.value.choices.calendars)
    // Nothing chosen: nothing is sent.
    assertNull(vm.save("class_quiet").await())
    assertTrue(sent.isEmpty())
    vm.set("class_quiet", "calendar", JsonPrimitive("Clases"))
    assertEquals("r9", vm.save("class_quiet").await()!!.id)
    assertEquals("""{"template":"class_quiet","values":{"calendar":"Clases"}}""", sent.single())
  }

  @Test
  fun `the ideas are read after the phone told the server what it has granted, each time they load`() = runTest {
    val calls = ArrayList<String>()
    val api = object : IdeasApi {
      override suspend fun tellGrants() { calls += "grants" }
      override suspend fun ideas(): RoutineIdeas { calls += "ideas"; return readIdeas() }
      override suspend fun fromTemplate(body: String) = RoutineResult.Unreachable
    }
    val vm = RoutineIdeasViewModel(api)
    vm.load()
    advanceUntilIdle()
    assertEquals(listOf("grants", "ideas"), calls)
    // Back from a setting: the screen loads again, and the grants go first again.
    vm.load()
    advanceUntilIdle()
    assertEquals(listOf("grants", "ideas", "grants", "ideas"), calls)
    assertTrue(vm.state.value.ideas != null)
  }

  @Test
  fun `a failure telling the grants still reads the ideas`() = runTest {
    val api = object : IdeasApi {
      override suspend fun tellGrants() = throw IllegalStateException("no connection")
      override suspend fun ideas() = readIdeas()
      override suspend fun fromTemplate(body: String) = RoutineResult.Unreachable
    }
    val vm = RoutineIdeasViewModel(api)
    vm.load()
    advanceUntilIdle()
    assertTrue(vm.state.value.ideas != null)
  }
}
