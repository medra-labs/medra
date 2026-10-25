package dev.medra.app.ui.render.sandbox

import dev.medra.app.ui.apps.readName
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Every kind of question a part's tool raises goes through one rule, and reading another app names that app. */
class SandboxAskedTest {
  @Test
  fun aToolIsAskedWithWhatTheCallDoesNotWithTheLineItShowsWhileItRuns() {
    val reply = dev.medra.app.data.Reply(403, """{"detail": {"permission": "ask", "tool": "alarm_clock_set", "title": "Cambiando la hora del Despertador", "effect": "write", "asks": "despertarte a las 07:20 la próxima mañana"}}""")
    val ask = dev.medra.app.data.MedraAppsClient.toolAnswer(reply).first as ToolAnswer.Ask
    assertEquals("despertarte a las 07:20 la próxima mañana", ask.asks)
    assertEquals(dev.medra.app.R.string.sandbox_wants_to, permissionWords(SandboxDocument.Asked.Tool, null, asks = true))
    // A tool the server has no question words for is named by its title after a colon, never after "quiere usar".
    assertEquals(dev.medra.app.R.string.sandbox_wants_tool, permissionWords(SandboxDocument.Asked.Tool, null, asks = false))
    assertEquals(dev.medra.app.R.string.sandbox_wants_network, permissionWords(SandboxDocument.Asked.Network, null, asks = true))
  }

  @Test
  fun eachKindOfToolIsAskedInItsOwnWords() {
    val table = listOf(
      "network:api.open-meteo.com" to SandboxDocument.Asked.Network,
      "network:ha.example:write" to SandboxDocument.Asked.Send,
      "routine:general/a1b2" to SandboxDocument.Asked.Routine,
      "routine:" to SandboxDocument.Asked.Tool,
      "routine_run" to SandboxDocument.Asked.Tool,
      "app:agua" to SandboxDocument.Asked.AppData,
      "app_data" to SandboxDocument.Asked.Tool,
      "app:" to SandboxDocument.Asked.Tool,
      "notes_read" to SandboxDocument.Asked.Tool,
      "cap:ocr" to SandboxDocument.Asked.Capability,
      "cap:speak" to SandboxDocument.Asked.Capability,
      "cap:listen" to SandboxDocument.Asked.Capability,
      "cap:translate" to SandboxDocument.Asked.Capability,
      "cap:fly" to SandboxDocument.Asked.Tool,
    )
    for ((tool, asked) in table) assertEquals(tool, asked, SandboxDocument.asked(tool))
    assertEquals("agua", SandboxDocument.appOf("app:agua"))
    assertNull(SandboxDocument.appOf("network:x.com"))
  }

  @Test
  fun aHostThePartOnlySendsToIsNeverReachedFromThePage() {
    // medra.send goes through the server under network:<host>:write; the page itself may reach only the hosts it reads.
    assertEquals(listOf("api.open-meteo.com"), SandboxDocument.hostsOf(listOf("network:api.open-meteo.com", "network:ha.example:write", "routine:general/a1b2")))
  }

  @Test
  fun anyToolButTheAppsOwnDataResolvesWithItsAnswerAndTheContextGoesApart() {
    // medra.fetch, medra.send and medra.routines read their answer; before, the context came back in its place.
    val context = JsonObject(mapOf("app" to JsonPrimitive("despertador")))
    val table = listOf(
      "net_fetch" to JsonObject(mapOf("url" to JsonPrimitive("https://api.example.org/x"))),
      "net_send" to JsonObject(mapOf("url" to JsonPrimitive("https://ha.example/api/x"), "method" to JsonPrimitive("POST"))),
      "routine_run" to JsonObject(mapOf("routine" to JsonPrimitive("general/a1b2"))),
      "routine_runs" to JsonObject(mapOf("routine" to JsonPrimitive("general/a1b2"))),
    )
    for ((tool, args) in table) {
      val (answer, change) = BridgeProtocol.answered(3, tool, args, "despertador", """{"run": "k1"}""", context).map { Json.parseToJsonElement(it) as JsonObject }
      assertEquals(tool, JsonPrimitive("""{"run": "k1"}"""), answer["value"])
      assertNull(tool, answer["context"])
      assertEquals(tool, context, change["context"])
    }
    // Without a context there is only the answer.
    assertEquals(1, BridgeProtocol.answered(4, "net_fetch", JsonObject(emptyMap()), "despertador", "text", null).size)
  }

  @Test
  fun aReadOfAnotherAppResolvesWithItsFiguresAndTheOwnDataWithTheContext() {
    // On the emulator the part got Comidas's own context back instead of Agua's figures, and JSON.parse threw.
    val figures = """{"id": "agua", "summary": {"today": 750}}"""
    val context = JsonObject(mapOf("app" to JsonPrimitive("comidas")))
    val read = JsonObject(mapOf("app" to JsonPrimitive("agua"), "action" to JsonPrimitive("read")))
    val (answer, change) = BridgeProtocol.answered(7, "app_data", read, "comidas", figures, context).map { Json.parseToJsonElement(it) as JsonObject }
    assertEquals(Json.parseToJsonElement(figures), answer["value"])
    assertNull(answer["context"])
    assertEquals(JsonPrimitive("context"), change["event"])
    // The app's own data, and any other tool, answer as before: one message with the context.
    val own = BridgeProtocol.answered(8, "app_data", JsonObject(mapOf("action" to JsonPrimitive("add"))), "comidas", "ok", context)
    assertEquals(1, own.size)
    assertEquals(context, (Json.parseToJsonElement(own.single()) as JsonObject)["context"])
  }

  @Test
  fun theQuestionNamesTheAppByWhatThePageSaysItReads() {
    // As GET /apps/comidas gives it (services/tests/test_app_reads.py).
    val raw = Json.parseToJsonElement("""{"id": "comidas", "reads": [{"app": "agua", "name": "Agua", "tool": "app:agua", "permission": "ask"}]}""") as JsonObject
    assertEquals("Agua", readName(raw, "agua"))
    assertNull(readName(raw, "otra"))
    assertNull(readName(JsonObject(emptyMap()), "agua"))
  }
}
