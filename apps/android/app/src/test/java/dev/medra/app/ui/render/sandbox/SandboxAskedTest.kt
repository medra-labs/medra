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
  fun eachKindOfToolIsAskedInItsOwnWords() {
    val table = listOf(
      "network:api.open-meteo.com" to SandboxDocument.Asked.Network,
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
