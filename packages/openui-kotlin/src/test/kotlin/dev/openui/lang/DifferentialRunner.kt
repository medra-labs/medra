package dev.openui.lang

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test

/**
 * Not a check on its own. When DIFF_INPUT and DIFF_OUTPUT are set it reads one JSON object per line (id, text)
 * and writes the canonical result of each, in the same shape as the TypeScript reference, so the two can be
 * compared offline on any programs, not only the fixtures.
 */
class DifferentialRunner {
  private val library = Library.parse(File(System.getenv("OPENUI_FIXTURES") ?: "spec/fixtures/1.0", "library.json").readText())
  private val functions: Map<String, FunctionImpl> = mapOf("Upper" to { p -> ((p["text"] as? String) ?: "").uppercase() })

  @Test
  fun run() {
    val input = System.getenv("DIFF_INPUT")
    val output = System.getenv("DIFF_OUTPUT")
    assumeTrue(input != null && output != null)
    val out = StringBuilder()
    for (line in File(input!!).readLines().filter { it.isNotBlank() }) {
      val o = Json.parseToJsonElement(line).jsonObject
      val id = o["id"]!!
      val text = (o["text"] as JsonPrimitive).content
      val rec = try {
        val program = OpenUiParser.parse(text, library)
        val runtime = Runtime(functions)
        val r = program.render(runtime)
        val s = program.summary(runtime)
        JsonObject(mapOf(
          "id" to id,
          "root" to s.tree(r.root),
          "errors" to JsonArray(r.errors.map { e -> JsonObject(mapOf("code" to JsonPrimitive(e.code), "statementId" to (e.statementId?.let { JsonPrimitive(it) } ?: JsonNull))) }),
          "unresolved" to JsonArray(r.unresolved.map { JsonPrimitive(it) }),
          "orphans" to JsonArray(r.orphans.map { JsonPrimitive(it) }),
          "incomplete" to JsonPrimitive(r.incomplete),
          "state" to JsonObject(r.state.mapValues { s.value(it.value) }),
        ))
      } catch (e: Throwable) {
        JsonObject(mapOf("id" to id, "crash" to JsonPrimitive(e.toString())))
      }
      out.appendLine(rec.toString())
    }
    File(output!!).writeText(out.toString())
  }
}
