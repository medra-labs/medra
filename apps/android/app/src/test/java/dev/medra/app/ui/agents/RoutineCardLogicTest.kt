package dev.medra.app.ui.agents

import dev.medra.app.data.Agent
import dev.medra.app.data.DataField
import dev.medra.app.data.Routine
import dev.medra.app.data.RoutineResult
import dev.medra.app.data.RoutinesClient
import dev.medra.app.data.TryLast
import dev.medra.app.data.TryLastStep
import dev.medra.app.data.Wake
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A routine's card read from the server's JSON: its four parts, what blocks Activar, its status lines and its buttons. */
class RoutineCardLogicTest {
  /** The card of "Clase en silencio" as `GET /agents/{agent}/routines` gives it, a draft with one problem and one warning. */
  private val card = """
    [{"id":"r1","agent":"general","name":"Clase en silencio","conversation":"c","paused":true,"proposed":false,
      "when":[{"kind":"calendar","match":{"calendar":"Clases"},"held":true}],
      "when_said":["Mientras dure un evento de «Clases»"],
      "only_if_said":{"all":true,"said":"Todo esto se cumple","lines":["Tipo de día es laborable"]},
      "problems":[{"part":"step 1","code":"needs","need":"dnd_access","where":"android_dnd","text":"Medra necesita acceso a No molestar","fix":"Permítelo en Ajustes"}],
      "warnings":[{"part":"routine","code":"note","need":"battery_exempt","where":"android_battery","text":"El móvil puede retrasarla","fix":"Elige Sin restricciones"}],
      "plan":{"rows":[{"phase":"steps","index":0,"kind":"phone","by":"fixed","describe":"No molestar: activado","only_if":{"all":true,"said":"","lines":["Llueve"]}}],
              "changes":["No molestar"],"reads":["calendario"],"restore":"Vuelve como estaba"},
      "status_said":null,"until_said":"Hasta el 2026-11-01","on_phone_said":"Se hace en el móvil, también sin conexión",
      "notes":"","template":{"id":"class_quiet","version":1,"values":{"calendar":"Clases"}},"template_newer":2,
      "data":[{"token":"{{trigger.ends}}","title":"hora de fin","from":"trigger"}],
      "origin":{"kind":"repeat","pattern":"app_at_time","key":"x","seen":9,"of":10,"period":"nights"}}]
  """.trimIndent()

  private fun routine(): Routine = RoutinesClient.routines(card).single()

  @Test
  fun `the card reads its four parts, its status and why it cannot be turned on yet`() {
    val r = routine()
    val view = cardOf(r)
    assertEquals(listOf("Mientras dure un evento de «Clases»"), view.whenLines)
    assertNull(view.hourLine)
    assertEquals(listOf("Tipo de día es laborable"), view.onlyIf!!.lines)
    assertEquals("Vuelve como estaba", view.restore)
    assertEquals(listOf("Llueve"), r.plan!!.rows.single().onlyIf!!.lines)
    assertEquals(listOf("dnd_access"), view.blockers.map { it.need })
    assertEquals(listOf("battery_exempt"), view.warnings.map { it.need })
    assertEquals(listOf("Hasta el 2026-11-01", "Se hace en el móvil, también sin conexión"), view.status)
    assertEquals(2, view.newer)
    assertEquals(OriginLine(9, 10, "nights", null), originLine(r))
    assertEquals("class_quiet", r.template!!.id)
  }

  @Test
  fun `which buttons show, and Activar is blocked while a problem is there`() {
    val r = routine()
    val view = cardOf(r)
    assertEquals(listOf(CardButton.Activate, CardButton.TryNow, CardButton.TryLast, CardButton.TakeTemplate), view.buttons)
    assertFalse(view.canActivate())
    assertFalse(showsPause(r))
    // Sorted out, it can be turned on; once on, Pausar shows and Activar goes.
    assertTrue(cardOf(r.copy(problems = emptyList())).canActivate())
    val on = cardOf(r.copy(paused = false, problems = emptyList()))
    assertFalse(CardButton.Activate in on.buttons)
    assertTrue(showsPause(r.copy(paused = false)))
    // Without checks there is nothing for "Probar con lo último" to say; without a newer template nothing is offered.
    val plain = r.copy(onlyIfSaid = null, plan = r.plan!!.copy(rows = r.plan!!.rows.map { it.copy(onlyIf = null) }), templateNewer = null)
    assertEquals(listOf(CardButton.Activate, CardButton.TryNow), cardOf(plain).buttons)
    // A routine with only a prompt has no plan: no Probar on its card.
    assertEquals(listOf(CardButton.Activate), cardOf(r.copy(plan = null, onlyIfSaid = null, templateNewer = null)).buttons)
  }

  @Test
  fun `the hour that can be changed in place is the line of the old schedule, after the triggers`() {
    val r = routine().copy(schedule = dev.medra.app.data.Schedule("day", at = "07:00"), whenSaid = listOf("Mientras dure un evento de «Clases»", "Cada día a las 07:00"))
    assertEquals(1, cardOf(r).hourLine)
    assertNull(cardOf(r.copy(whenSaid = listOf("Mientras dure un evento de «Clases»"))).hourLine)
  }

  @Test
  fun `notes show only when a thinking agent's routine keeps some`() {
    assertNull(cardOf(routine()).notes)
    assertEquals("Duerme mejor los martes", cardOf(routine().copy(notes = "Duerme mejor los martes")).notes)
  }

  // Every place the server says a fix is made (wake/admit.py, NEEDS), and where the button goes.
  @Test
  fun `every fix place the server names has its place or none`() {
    val table = mapOf(
      "android" to FixPlace.AppDetails,
      "android_notifications" to FixPlace.NotificationAccess,
      "android_dnd" to FixPlace.DndAccess,
      "android_alarms" to FixPlace.ExactAlarms,
      "android_full_screen" to FixPlace.FullScreen,
      "android_post" to FixPlace.AppNotifications,
      "android_battery" to FixPlace.Battery,
      "home_assistant" to FixPlace.HomeAssistant,
      "signals" to FixPlace.Learning,
      "settings" to FixPlace.Advanced,
      "push" to null,
      "alarm_clock" to null,
      null to null,
    )
    table.forEach { (where, place) -> assertEquals(where.toString(), place, fixPlaceOf(where)) }
    assertTrue(table.filterKeys { it?.startsWith("android") == true }.values.all { it!!.android })
    assertTrue(FixPlace.entries.filter { !it.android }.all { it in table.values })
  }

  @Test
  fun `a text shows each value by name and keeps its token, nobody types braces`() {
    val fields = listOf(DataField("{{trigger.ends}}", "hora de fin"), DataField("{{read.tiempo.rain_chance}}", "probabilidad de lluvia"))
    val kept = "En clase hasta las {{trigger.ends}}"
    val shown = shownText(kept, fields)
    assertEquals("En clase hasta las [hora de fin]", shown)
    assertFalse("{{" in shown)
    assertEquals(kept, keptText(shown, fields))
    val (added, cursor) = withField("Lluvia: ", 8, fields[1])
    assertEquals("Lluvia: [probabilidad de lluvia]", added)
    assertEquals(added.length, cursor)
    assertEquals("Lluvia: {{read.tiempo.rain_chance}}", keptText(added, fields))
    // A cursor past the end puts it at the end.
    assertEquals("a [hora de fin]", withField("a", 99, fields[0]).first)
    // Never stuck to a word on either side.
    assertEquals("Hasta las [hora de fin] hoy", withField("Hasta las hoy", 10, fields[0]).first)
    assertEquals("[hora de fin] Tu hora.", withField("Tu hora.", 0, fields[0]).first)
  }

  @Test
  fun `what each step would have done with the last real start`() {
    val tried = TryLast("held", "No se haría: llueve", listOf(TryLastStep(0, "phone", "skip"), TryLastStep(1, "phone", "run")))
    assertEquals(mapOf(0 to "skip", 1 to "run"), wouldOf(tried))
    assertTrue(wouldOf(null).isEmpty())
  }

  @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @After fun tearDown() = Dispatchers.resetMain()

  private inner class Server : RoutinesApi {
    var routine = routine().copy(notes = "Lo que vi")
    var taken = false
    val bodies = ArrayList<String>()

    override suspend fun list(agent: String) = listOf(routine)
    override suspend fun create(agent: String, body: String) = RoutineResult.Unreachable
    override suspend fun update(agent: String, id: String, body: String): RoutineResult {
      bodies += body
      if ("\"notes\":\"\"" in body) routine = routine.copy(notes = "")
      return RoutineResult.Saved(routine)
    }
    override suspend fun delete(agent: String, id: String) = true
    override suspend fun wake(agent: String, id: String) = true
    override suspend fun log(agent: String?): List<Wake> = emptyList()
    override suspend fun agent(id: String) = Agent(id, "Medra", "sparkles", "")
    override suspend fun takeTemplate(agent: String, id: String): RoutineResult {
      taken = true
      routine = routine.copy(templateNewer = null)
      return RoutineResult.Saved(routine)
    }
  }

  @Test
  fun `clearing notes and taking a newer template are done only when the server reads them back`() = runTest {
    val server = Server()
    val vm = RoutinesViewModel("general", server)
    advanceUntilIdle()
    assertTrue(vm.setNotes("r1", "").await())
    assertEquals(notesBody(""), server.bodies.last())
    // A change the server did not keep is not shown as done.
    assertFalse(vm.setNotes("r1", "Otra cosa").await())
    assertFalse(server.taken)
    assertTrue(vm.takeTemplate("r1").await())
    assertNull(vm.state.value.routines!!.single().templateNewer)
  }
}
