package dev.medra.app.ui.apps

import dev.medra.app.data.LiveInfo
import dev.medra.app.data.MedraApp
import dev.medra.app.data.MedraAppDetail
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.data.Reply
import dev.medra.app.data.RefreshOutcome
import dev.medra.app.data.Routine
import dev.medra.app.data.RoutineFill
import dev.medra.app.ui.agents.FillNotify
import dev.medra.app.ui.agents.HOME_DAY
import dev.medra.app.ui.agents.cardOf
import dev.medra.app.ui.agents.filledAppItems
import dev.medra.app.ui.agents.filledAppValue
import dev.medra.app.ui.agents.fillBody
import dev.medra.app.ui.agents.readWords
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** An app routines fill on the phone (docs/plans/agent-filled-apps.md, P2): its states, its refresh, its widgets, its routine card. */
class FilledAppTest {
  private val app = MedraApp("tu-dia", "Tu día", "sun", "filled", "Llenada por una rutina", templateKind = "live")

  private fun detail(state: String?, failed: Boolean = false, source: String = "routine") =
    MedraAppDetail(app, program = "", live = LiveInfo(source = source, state = state, failed = failed))

  @Test
  fun `one rule says what the bottom of a filled app shows, for every state`() {
    val table = listOf(
      AppPageState(detail = detail("current")) to FilledLine.None,
      AppPageState(detail = detail("stale")) to FilledLine.None,
      AppPageState(detail = detail("hidden")) to FilledLine.None,
      AppPageState(detail = detail("waiting")) to FilledLine.None,
      AppPageState(detail = detail("current", failed = true)) to FilledLine.Retry,
      AppPageState(detail = detail("current"), making = true) to FilledLine.Making,
      AppPageState(detail = detail("current", failed = true), notice = AppNotice("Actualizado")) to FilledLine.Notice,
      AppPageState(detail = detail("stale"), making = true, outside = OutsideAsk("2026-10-29T07:30:00+01:00")) to FilledLine.AskOutside,
      // Another live app keeps its own lines; a note app has none.
      AppPageState(detail = detail("current", failed = true, source = "agent")) to FilledLine.None,
      AppPageState(detail = MedraAppDetail(app, program = "")) to FilledLine.None,
    )
    for ((state, expected) in table) assertEquals(state.toString(), expected, filledLine(state))
  }

  @Test
  fun `the next time is said today or tomorrow`() {
    val today = LocalDate.of(2026, 10, 28)
    val at = { t: String -> "a las $t" }
    val tomorrow = { t: String -> "mañana a las $t" }
    assertEquals("a las 21:00", nextTimeText("2026-10-28T21:00:00Z", today, ZoneOffset.UTC, at, tomorrow))
    assertEquals("mañana a las 07:30", nextTimeText("2026-10-29T07:30:00Z", today, ZoneOffset.UTC, at, tomorrow))
    assertNull(nextTimeText(null, today, ZoneOffset.UTC, at, tomorrow))
    assertNull(nextTimeText("pronto", today, ZoneOffset.UTC, at, tomorrow))
  }

  @Test
  fun `a refresh outside every window asks, too soon waits, and the rest is read as before`() {
    val outside = """{"detail":{"message":"its time has passed","reason":"outside_window","next":"2026-10-29T07:30:00+01:00"}}"""
    assertEquals(RefreshOutcome.OutsideWindow("2026-10-29T07:30:00+01:00"), MedraAppsClient.refreshOutcome(Reply(409, outside)))
    assertEquals(RefreshOutcome.Failed, MedraAppsClient.refreshOutcome(Reply(409, """{"detail":"another"}""")))
    assertEquals(RefreshOutcome.TooSoon(40), MedraAppsClient.refreshOutcome(Reply(429, "", retryAfter = 40)))
    assertEquals(RefreshOutcome.Failed, MedraAppsClient.refreshOutcome(Reply(500, "")))
  }

  @Test
  fun `each of an app's widgets draws its own program, only when it was written`() {
    val raw = Json.parseToJsonElement(
      """{"widgets":[{"id":"main","program":"root = Reply([a])","written":true},{"id":"frase","program":"root = Reply([b])","written":true},{"id":"vieja","program":"root = Reply([c])","written":false}]}""",
    ) as JsonObject
    val d = MedraAppDetail(app, program = "root = Reply([page])", raw = raw)
    assertEquals("root = Reply([a])", programOf(d, AppSurface.Widget))
    assertEquals("root = Reply([b])", programOf(d, AppSurface.Widget, "frase"))
    assertNull(programOf(d, AppSurface.Widget, "vieja"))
    assertNull(programOf(d, AppSurface.Widget, "nada"))
    assertEquals("root = Reply([page])", programOf(d, AppSurface.Page, "frase"))
  }

  @Test
  fun `a filled app's live block says its state`() {
    val live = MedraAppsClient.liveInfo(JsonObject(mapOf("source" to JsonPrimitive("routine"), "state" to JsonPrimitive("stale"))))!!
    assertEquals("stale", live.state)
    assertEquals(true, live.filled)
  }

  @Test
  fun `a routine that fills an app shows where it writes, what it reads and when it notifies`() {
    val routine = Routine("r1", "general", "Tu día", conversation = "c", fills = "tu-dia", reads = listOf("weather_here", "calendar_today", "unknown"), fill = RoutineFill(notify = "always", until = "14:00"))
    val fill = cardOf(routine).fill!!
    assertEquals("tu-dia", fill.app)
    assertEquals(FillNotify.Always, fill.notify)
    assertEquals("14:00", fill.until)
    assertNull(cardOf(routine.copy(fills = null)).fill)
    assertEquals(FillNotify.Changed, FillNotify.of(null))
    assertEquals(FillNotify.Never, FillNotify.of("never"))
    // Every read the server names has words; one the phone does not know shows its key.
    for (key in listOf("weather_here", "apps_today", "away_block", "calendar_today", "sleep_last_night")) assertNotNull(key, readWords(key))
    assertNull(readWords("unknown"))
    val body = Json.parseToJsonElement(fillBody(RoutineFill(onOpen = true, notify = "never", important = listOf("weather")))) as JsonObject
    val sent = body["fill"] as JsonObject
    assertEquals(JsonPrimitive("never"), sent["notify"])
    assertEquals(JsonPrimitive(true), sent["on_open"])
    assertEquals(JsonArray(listOf(JsonPrimitive("weather"))), sent["important"])
  }

  @Test
  fun `the filled-app slot offers Tu día once, the person's filled apps and a new one by name`() {
    val listed = listOf(HOME_DAY to "Tu día", "semana" to "Tu semana")
    val items = filledAppItems(listed, HOME_DAY, "Tu día") { "Nueva: $it" }
    assertEquals(listOf(HOME_DAY, "semana"), items.map { it.key })
    val fresh = filledAppItems(emptyList(), "new:Antes de entrenar", "Tu día") { "Nueva: $it" }
    assertEquals(listOf(HOME_DAY, "new:Antes de entrenar"), fresh.map { it.key })
    assertEquals("Nueva: Antes de entrenar", fresh.last().title)
    assertEquals("semana", filledAppValue("semana", items))
    assertEquals("new:Mi noche", filledAppValue(" Mi noche ", items))
  }
}
