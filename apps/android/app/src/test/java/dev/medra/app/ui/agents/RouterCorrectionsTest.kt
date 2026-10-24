package dev.medra.app.ui.agents

import dev.medra.app.data.EventRule
import dev.medra.app.data.Routine
import dev.medra.app.data.RouterClient
import dev.medra.app.data.RoutinesClient
import dev.medra.app.data.RouterView
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Routed notifications on the phone: every kind of event rule the server has survives the routine editor (the editor
 * shows what it can and sends the rest back as it came), and a wake the router caused carries what correcting it needs.
 */
class RouterCorrectionsTest {
  private fun routine(events: List<EventRule>) = Routine("r1", "general", "Avisos", "p", null, events, conversation = "w_general_r1")

  // Every kind of event rule the server has (services/src/medra/wake/routines.py, MATCH_KEYS and ROUTED), with the switch
  // the editor shows for it, or null when the editor keeps it as it is.
  private val table = listOf(
    EventRule("note_written") to WakeEvent.NoteWritten,
    EventRule("note_written", mapOf("note" to "Compra")) to WakeEvent.NoteWritten,
    EventRule("app_entry", mapOf("app" to "agua")) to WakeEvent.AppEntry,
    EventRule("conversation_ended", mapOf("agent" to "study")) to WakeEvent.ConversationEnded,
    EventRule("live_app_refreshed") to WakeEvent.LiveAppRefreshed,
    EventRule("visit_ended") to null,
    EventRule("visit_ended", mapOf("category" to "gym")) to null,
    EventRule("notification") to null,
    EventRule("notification", mapOf("app" to "com.example.bank")) to null,
    EventRule("notification", routed = true) to null,
    EventRule("app_entry", mapOf("app" to "agua", "other" to "x")) to null,
  )

  @Test
  fun `one rule says which event rules the editor can change, over every kind`() {
    for ((rule, event) in table) assertEquals(rule.toString(), event, editable(rule))
  }

  @Test
  fun `saving a routine from the editor never drops a rule it cannot show`() {
    for ((rule, _) in table) {
      val draft = RoutineDraft.of(routine(listOf(rule)))
      assertEquals(rule.toString(), listOf(rule), draft.rules())
      assertTrue(rule.toString(), draft.problems().isEmpty())
      // And as the server reads the body.
      val sent = RoutinesClient.json.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(EventRule.serializer()), Json.parseToJsonElement(draft.body()).jsonObject["events"]!!.jsonArray)
      assertEquals(rule.toString(), listOf(rule), sent)
    }
    // A switch turned on beside a kept rule keeps both.
    val both = RoutineDraft.of(routine(listOf(EventRule("notification", routed = true)))).let { it.copy(events = it.events + (WakeEvent.NoteWritten to "")) }
    assertEquals(listOf(EventRule("note_written"), EventRule("notification", routed = true)), both.rules())
    assertTrue(Json.parseToJsonElement(both.body()).toString().contains("\"routed\":true"))
  }

  @Test
  fun `a routed wake carries the agents it could go to and the correction made`() {
    val wakes = RoutinesClient.wakes(
      """[{"id":"k1","agent":"general","routine":"r1","trigger":{"kind":"event","event":"notification","detail":{"app":"a.b","label":"Escuela"},
         "routing":{"agents":["general"],"scores":{"general":1.0},"text":"Escuela Aviso"}},"at":"2026-10-24T08:00+02:00","conversation":"w","outcome":"done",
         "correct":{"others":[{"id":"planner","name":"Planner","icon":"calendar"}],"done":null}},
         {"id":"k2","agent":"general","routine":"r1","trigger":{"kind":"event","event":"notification"},"at":"2026-10-24T07:00+02:00","conversation":"w","outcome":"done",
         "correct":{"others":[],"done":{"to":"planner","at":"2026-10-24T08:01+02:00","fixed":true}}},
         {"id":"k3","agent":"general","routine":"r1","trigger":{"kind":"time","slot":"2026-10-24T06:00+02:00"},"at":"2026-10-24T06:00+02:00","conversation":"w","outcome":"done"}]""",
    )
    assertEquals(listOf("planner"), wakes[0].correct!!.others.map { it.id })
    assertNull(wakes[0].correct!!.done)
    assertTrue(wakes[1].correct!!.done!!.fixed)
    assertNull(wakes[2].correct)
    assertEquals("""{"wake":"k1"}""", RouterClient.correctionBody("k1", null))
    assertEquals("""{"wake":"k1","to":"planner"}""", RouterClient.correctionBody("k1", "planner"))
  }

  @Test
  fun `what corrections taught an agent is read whole`() {
    val view = RouterClient.json.decodeFromString<RouterView>(
      """{"agent":"planner","examples":[{"id":"e1","text":"Aviso de Nerea","positive":true,"at":"2026-10-24T08:01:00+02:00"}],
         "keywords":[{"word":"nerea","weight":0.5,"at":"2026-10-24T08:01:00+02:00","used":null}],"set":{"examples":[],"keywords":["aviso"]}}""",
    )
    assertEquals("e1", view.examples.single().id)
    assertEquals(0.5, view.keywords.single().weight, 0.0)
    assertEquals(listOf("aviso"), view.set.keywords)
    assertTrue(RouterView().isEmpty)
  }
}
