package dev.medra.app.data

import dev.medra.app.contract.Piece
import dev.openui.lang.Library
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MedraAppsClientTest {
  /** The offer event as services/README.md shows it. */
  private val offerJson =
    """{"type": "offer", "id": "offer-tracker-agua", "kind": "app", "title": "Tracker: Agua", "name": "Agua",
       "reads": ["Its own note"], "keeps": ["Stays here"], "unlocks": ["Today against your goal", "Your average"],
       "template": "tracker", "params": {"what": "Agua", "unit": "L", "goal": 2, "mode": "total"},
       "why": "You count your water most days.", "language": "es"}"""

  @Test
  fun `an offer event becomes an app offer with its params untouched`() {
    val line = "data: " + Json.encodeToString(JsonObject.serializer(), JsonObject(mapOf("type" to JsonPrimitive("offer"), "text" to JsonPrimitive(offerJson))))
    val event = AssistantClient.event(line) as AssistantEvent.Offer
    val offer = event.offer
    assertEquals("offer-tracker-agua", offer.id)
    assertEquals("Tracker: Agua", offer.title)
    assertEquals("Agua", offer.name)
    assertEquals(listOf("Its own note"), offer.reads)
    assertEquals(listOf("Stays here"), offer.keeps)
    assertEquals(2, offer.unlocks.size)
    assertEquals("tracker", offer.template)
    assertEquals("2", (offer.params["goal"] as JsonPrimitive).content)
    assertEquals("es", offer.language)
  }

  @Test
  fun `making an offer posts its template, params and language`() {
    val offer = MedraAppsClient.offer(offerJson)!!
    val body = Json.parseToJsonElement(MedraAppsClient.makeBody(offer, widget = false)).jsonObject
    assertEquals("tracker", (body["template"] as JsonPrimitive).content)
    assertEquals(offer.params, body["params"])
    assertEquals("es", (body["language"] as JsonPrimitive).content)
    assertEquals("false", (body["widget"] as JsonPrimitive).content)
  }

  @Test
  fun `an offer that is not an app, or has no template, is not shown`() {
    assertNull(MedraAppsClient.offer("""{"kind": "skill", "template": "x"}"""))
    assertNull(MedraAppsClient.offer("""{"kind": "app", "title": "No template"}"""))
    assertNull(MedraAppsClient.offer("not json"))
  }

  @Test
  fun `a context that names an app and an entry is routed, anything else goes to the model`() {
    val call = MedraAppsClient.route(Json.parseToJsonElement("""{"app": "agua-1", "entry": {"value": "0.5"}}"""))
    assertEquals(AppEntryCall("agua-1", Json.parseToJsonElement("""{"value": "0.5"}""").jsonObject), call)
    assertNull(MedraAppsClient.route(Json.parseToJsonElement("""["Passport", "Charger"]""")))
    assertNull(MedraAppsClient.route(Json.parseToJsonElement("""{"app": "agua-1"}""")))
    assertNull(MedraAppsClient.route(Json.parseToJsonElement("""{"app": "", "entry": {}}""")))
    assertNull(MedraAppsClient.route(null))
  }

  @Test
  fun `the list and an app's page are read as the backend sends them`() {
    val row = """{"id": "agua-1", "kind": "app", "name": "Agua", "icon": "notebook-text", "template": "tracker", "template_name": "Tracker",
      "description": "A value with a date.", "state": "paused", "widget": false, "note": "App - Agua", "created": "2026-10-18"}"""
    val apps = MedraAppsClient.apps("[$row]")
    assertEquals(1, apps.size)
    assertTrue(apps[0].paused)
    assertEquals("Tracker", apps[0].templateName)
    assertEquals("App - Agua", apps[0].note)
    val detail = MedraAppsClient.detail(row.dropLast(1) + """, "program": "root = Reply([])", "data": {"entries": [{"date": "2026-10-18", "value": 1.5}], "ignored_lines": 2, "summary": {"ring_sub": "1.5 L / 2 L"}}}""")
    assertEquals("root = Reply([])", detail.program)
    assertEquals(1, detail.entries)
    assertEquals(2, detail.ignoredLines)
    assertEquals("1.5 L / 2 L", (detail.summary["ring_sub"] as JsonPrimitive).content)
  }

  @Test
  fun `the backend's words for a refusal are read from its detail`() {
    assertEquals("the app is paused", MedraAppsClient.errorText("""{"detail": "the app is paused"}"""))
    assertNull(MedraAppsClient.errorText("oops"))
  }

  private val library = Library.parse(File("../../../packages/library/generated/library.json").readText())

  /** A tracker's screen as the backend fills it: a field for the value and a button that logs it. */
  private val tracker =
    """
    root = Reply([ring, form, log])
    ${'$'}in_value = ""
    ring = Ring(0.25, "Agua", "0.5 L / 2 L")
    form = Form([{"kind": "text", "label": "Cuánto", "value": ${'$'}in_value}])
    log = Button("Apuntar", @ToAssistant("Apuntar " + ${'$'}in_value, {"app": "agua-1", "entry": {"value": ${'$'}in_value}}))
    """.trimIndent()

  @Test
  fun `a button of an app posts its entry with what was typed, and the model is not told`() {
    val said = ArrayList<String>()
    val calls = ArrayList<AppEntryCall>()
    val session = OpenUiSessions.open(library, null, app = { calls += it }) { said += it }.also { it.push(tracker); it.end() }
    val screen = OpenUiMapper.screen(session)
    val form = (screen.piece as Piece.Group).children.first { it is Piece.Form } as Piece.Form
    assertTrue(screen.live!!.write(form.id!!, "fields/0/value", "0.5"))
    val log = (screen.piece as Piece.Group).children.first { it is Piece.Button } as Piece.Button
    session.click(log.id!!)
    assertEquals(emptyList<String>(), said)
    assertEquals(listOf(AppEntryCall("agua-1", Json.parseToJsonElement("""{"value": "0.5"}""").jsonObject)), calls)
  }

  @Test
  fun `without an apps endpoint the same button goes to the model with its context`() {
    val said = ArrayList<String>()
    val session = OpenUiSessions.open(library, null) { said += it }.also { it.push(tracker); it.end() }
    val log = (OpenUiMapper.screen(session).piece as Piece.Group).children.first { it is Piece.Button } as Piece.Button
    session.click(log.id!!)
    assertEquals(1, said.size)
    assertTrue(said[0].contains("Context: ") && said[0].contains("agua-1"))
  }

  @Test
  fun `a fresh session starts the values again, so the field is empty after an entry`() {
    val first = OpenUiSessions.open(library, null) {}.also { it.push(tracker); it.end() }
    val screen = OpenUiMapper.screen(first)
    val form = (screen.piece as Piece.Group).children.first { it is Piece.Form } as Piece.Form
    screen.live!!.write(form.id!!, "fields/0/value", "0.5")
    val kept = OpenUiSessions.open(library, first) {}.also { it.push(tracker); it.end() }
    val fresh = OpenUiSessions.open(library, first, fresh = true) {}.also { it.push(tracker); it.end() }
    fun value(s: dev.openui.lang.Session) = (((OpenUiMapper.screen(s).piece as Piece.Group).children.first { it is Piece.Form } as Piece.Form).fields[0] as dev.medra.app.contract.Field.Text).value
    assertEquals("0.5", value(kept))
    assertNotNull(value(fresh))
    assertEquals("", value(fresh))
  }

  @Test
  fun `a 404 for the app means it was deleted, but apps being off on the server does not`() {
    assertEquals(AppRead.Gone, MedraAppsClient.readOf(Reply(404, """{"detail": "there is no such app"}""")))
    assertEquals(AppRead.Unreachable, MedraAppsClient.readOf(Reply(404, """{"detail": "apps are turned off"}""")))
    assertEquals(AppRead.Unreachable, MedraAppsClient.readOf(Reply(500, "")))
    val found = MedraAppsClient.readOf(Reply(200, """{"id": "agua", "name": "Agua", "program": "", "created": "2026-10-19", "template": "hydration", "note": "App - Agua 2"}"""))
    assertEquals("2026-10-19|hydration|App - Agua 2", (found as AppRead.Found).detail.app.incarnation)
  }
}
