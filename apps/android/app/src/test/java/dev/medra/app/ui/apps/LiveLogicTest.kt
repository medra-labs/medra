package dev.medra.app.ui.apps

import dev.medra.app.data.LiveInfo
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.data.RefreshOutcome
import dev.medra.app.data.Reply
import dev.medra.app.widgets.AppFace
import dev.medra.app.widgets.showsBottomLine
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveLogicTest {
  /** A live app as services/README.md (Live apps) shows `GET /apps/{id}`. */
  private fun liveJson(stale: Boolean = false, failed: Boolean = false, updated: String? = "\"Actualizado a las 09:00\"", source: String = "weather") =
    """{"id": "tiempo-vigo", "kind": "app", "name": "Tiempo en Vigo", "icon": "sun", "template": "weather", "template_name": "Tiempo",
       "template_kind": "live", "state": "active", "widget": true, "note": "", "inputs": [],
       "program": "root = Reply([now])\nnow = Stat(\"Vigo\", \"14 °C\", \"10 – 16 °C\")",
       "widget_program": "root = Reply([now, rain])\nnow = Stat(\"Vigo\", \"14 °C\", \"10 – 16 °C\")\nrain = Stat(\"Lluvia\", \"20 %\")",
       "data": {"entries": [], "ignored_lines": 0, "summary": {"now_text": "14 °C", "condition_text": "Nublado"}},
       "live": {"source": "$source", "every_minutes": 30, "updated_at": "2026-10-19T09:00:00+02:00",
                "updated_text": $updated, "next_at": "2026-10-19T09:30:00+02:00", "stale": $stale,
                "failed": $failed, "failed_at": ${if (failed) "\"2026-10-19T09:40:00+02:00\"" else "null"}, "error": ${if (failed) "\"timeout\"" else "null"},
                "tools_used": ["weather_forecast"]}}"""

  private val words = LiveWords("Actualizando…", "No se pudo actualizar · %1\$s", "No se pudo actualizar")

  @Test
  fun `the live block is read with every field`() {
    val detail = MedraAppsClient.detail(liveJson())
    assertTrue(detail.app.live)
    assertEquals("live", detail.app.templateKind)
    val live = detail.live!!
    assertEquals("weather", live.source)
    assertEquals(30, live.everyMinutes)
    assertEquals("Actualizado a las 09:00", live.updatedText)
    assertEquals("2026-10-19T09:30:00+02:00", live.nextAt)
    assertFalse(live.stale)
    assertFalse(live.failed)
    assertNull(live.error)
    assertEquals(listOf("weather_forecast"), live.toolsUsed)
  }

  @Test
  fun `a note app has no live block and is not live`() {
    val detail = MedraAppsClient.detail("""{"id": "agua", "name": "Agua", "template": "tracker", "template_kind": "note", "program": "", "data": {"summary": {}}}""")
    assertNull(detail.live)
    assertFalse(detail.app.live)
    // An older backend sends no template_kind: it is a note app.
    assertFalse(MedraAppsClient.app(kotlinx.serialization.json.Json.parseToJsonElement("""{"id": "x"}""") as kotlinx.serialization.json.JsonObject).live)
  }

  @Test
  fun `a failed try keeps its error and when it was`() {
    val live = MedraAppsClient.detail(liveJson(failed = true)).live!!
    assertTrue(live.failed)
    assertEquals("timeout", live.error)
    assertEquals("2026-10-19T09:40:00+02:00", live.failedAt)
  }

  @Test
  fun `phases follow the block, and making wins over everything`() {
    assertNull(livePhase(null, making = true))
    assertEquals(LivePhase.Fresh, livePhase(LiveInfo(), making = false))
    assertEquals(LivePhase.Stale, livePhase(LiveInfo(stale = true), making = false))
    assertEquals(LivePhase.Failed, livePhase(LiveInfo(stale = true, failed = true), making = false))
    assertEquals(LivePhase.Making, livePhase(LiveInfo(failed = true), making = true))
  }

  @Test
  fun `the line says when, that it is being made, or that it failed and when the last screen is from`() {
    val live = LiveInfo(updatedText = "Actualizado a las 09:00")
    assertEquals("Actualizado a las 09:00", liveLine(live, LivePhase.Fresh, words))
    assertEquals("Actualizado a las 09:00", liveLine(live, LivePhase.Stale, words))
    assertEquals("Actualizando…", liveLine(live, LivePhase.Making, words))
    assertEquals("No se pudo actualizar · Actualizado a las 09:00", liveLine(live.copy(failed = true), LivePhase.Failed, words))
    assertEquals("No se pudo actualizar", liveLine(LiveInfo(failed = true), LivePhase.Failed, words))
    assertNull(liveLine(LiveInfo(), LivePhase.Fresh, words))
    assertNull(liveLine(null, null, words))
  }

  @Test
  fun `a kept copy is due once its next time has passed, or when it was stale or never made`() {
    val live = LiveInfo(updatedAt = "2026-10-19T09:00:00+02:00", nextAt = "2026-10-19T09:30:00+02:00")
    assertFalse(isDue(live, Instant.parse("2026-10-19T07:10:00Z")))
    assertTrue(isDue(live, Instant.parse("2026-10-19T07:30:00Z")))
    assertTrue(isDue(live.copy(stale = true), Instant.parse("2026-10-19T07:10:00Z")))
    assertTrue(isDue(LiveInfo(), Instant.parse("2026-10-19T07:10:00Z")))
    assertFalse(isDue(null, Instant.EPOCH))
  }

  @Test
  fun `a refresh is made, too soon with the backend's wait, or failed`() {
    val made = MedraAppsClient.refreshOutcome(Reply(200, liveJson()))
    assertTrue(made is RefreshOutcome.Made)
    assertEquals(RefreshOutcome.TooSoon(12), MedraAppsClient.refreshOutcome(Reply(429, """{"detail": "the app was refreshed a moment ago"}""", retryAfter = 12)))
    assertEquals(RefreshOutcome.TooSoon(30), MedraAppsClient.refreshOutcome(Reply(429, "", retryAfter = null), fallbackWait = 30))
    assertEquals(RefreshOutcome.TooSoon(1), MedraAppsClient.refreshOutcome(Reply(429, "", retryAfter = 0)))
    assertEquals(RefreshOutcome.Failed, MedraAppsClient.refreshOutcome(Reply(404, """{"detail": "no app"}""")))
    assertEquals(RefreshOutcome.Failed, MedraAppsClient.refreshOutcome(Reply(200, "not json")))
  }

  @Test
  fun `a stat's texts are read from a program, escapes and all`() {
    assertEquals(listOf("Entrenos", "3", "esta semana"), callTexts("root = Reply([s])\ns = Stat(\"Entrenos\", \"3\", \"esta semana\")", "Stat"))
    assertEquals(listOf("Dice \"hola\"", "2"), callTexts("s = Stat(\"Dice \\\"hola\\\"\", \"2\", null)", "Stat"))
    assertNull(callTexts("root = Text(\"x\")", "Stat"))
    assertEquals("Entrenos · 3", statLine(null, "s = Stat(\"Entrenos\", \"3\")"))
    assertNull(statLine("s = Stat(\"Solo\")"))
  }

  @Test
  fun `a row of a live app shows its figure and when it is from`() {
    val weather = MedraAppsClient.detail(liveJson())
    assertEquals("14 °C · Nublado · Actualizado a las 09:00", rowLine(weather, words))
    val agent = MedraAppsClient.detail(liveJson(source = "agent").replace("\"template\": \"weather\"", "\"template\": \"live\""))
    assertEquals("Vigo · 14 °C · Actualizado a las 09:00", rowLine(agent, words))
    val failed = MedraAppsClient.detail(liveJson(failed = true))
    assertEquals("14 °C · Nublado · No se pudo actualizar · Actualizado a las 09:00", rowLine(failed, words))
    // Without the app's words, the backend's own updated text.
    assertEquals("14 °C · Nublado · Actualizado a las 09:00", rowLine(failed, null))
  }

  @Test
  fun `a live widget always has its line, a note widget only when old`() {
    val face = AppFace("a", "A", "sun", updatedAt = 1000)
    assertFalse(showsBottomLine(face, now = 2000))
    assertTrue(showsBottomLine(face.copy(liveLine = "Actualizado a las 09:00"), now = 2000))
    assertTrue(showsBottomLine(face.copy(stale = true), now = 2000))
  }
}
