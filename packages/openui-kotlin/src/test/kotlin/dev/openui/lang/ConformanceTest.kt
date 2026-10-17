package dev.openui.lang

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import kotlin.test.fail

/**
 * The level 1 conformance check of spec/fixtures/1.0 (README.md there): every case is read the way the spec says
 * and the canonical result is compared with expected.json.
 */
class ConformanceTest {
  private val root = File(System.getenv("OPENUI_FIXTURES") ?: "spec/fixtures/1.0")
  private val library = Library.parse(File(root, "library.json").readText())
  private val functions: Map<String, FunctionImpl> = mapOf("Upper" to { p -> (p["text"] as? String)?.uppercase() })

  private fun cases(area: String): List<File> = File(root, area).listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }

  @TestFactory fun grammar() = area("grammar")
  @TestFactory fun entry() = area("entry")
  @TestFactory fun streaming() = area("streaming")
  @TestFactory fun evaluation() = area("evaluation")
  @TestFactory fun errors() = area("errors")
  @TestFactory fun editing() = area("editing")

  private fun area(name: String) = cases(name).map { dir -> DynamicTest.dynamicTest("$name/${dir.name}") { check(dir) } }

  private fun check(dir: File) {
    val expected = Json.parseToJsonElement(File(dir, "expected.json").readText()).jsonObject
    val streamed = run(dir, streaming = true)
    compare(dir.name + " (streamed)", expected, streamed)
    if (File(dir, "chunks.json").exists()) {
      val joined = Json.parseToJsonElement(File(dir, "chunks.json").readText()).jsonArray.joinToString("") { (it as JsonPrimitive).content }
      compare(dir.name + " (batch)", expected, evaluate(joined, null))
    }
  }

  private fun run(dir: File, streaming: Boolean): JsonObject {
    val chunks = File(dir, "chunks.json")
    if (chunks.exists()) {
      val parser = OpenUiParser(library)
      Json.parseToJsonElement(chunks.readText()).jsonArray.forEach { parser.push((it as JsonPrimitive).content) }
      parser.end()
      return canonical(parser.program(), null)
    }
    val input = File(dir, "input.oui").readText()
    val patch = File(dir, "patch.oui")
    val text = if (patch.exists()) Editing.merge(input, patch.readText(), library) else input
    return evaluate(text, if (patch.exists()) text else null)
  }

  private fun evaluate(text: String, merged: String?): JsonObject = canonical(OpenUiParser.parse(text, library), merged)

  private fun canonical(program: Program, merged: String?): JsonObject {
    val runtime = Runtime(functions)
    val rendered = program.render(runtime)
    val summary = program.summary(runtime)
    val out = LinkedHashMap<String, JsonElement>()
    out["root"] = summary.tree(rendered.root)
    out["errors"] = JsonArray(rendered.errors.map { e -> JsonObject(buildMap {
      put("code", JsonPrimitive(e.code))
      put("statementId", e.statementId?.let { JsonPrimitive(it) } ?: JsonNull)
      put("source", JsonPrimitive(e.source))
      put("component", e.component?.let { JsonPrimitive(it) } ?: JsonNull)
      put("path", e.path?.let { JsonPrimitive(it) } ?: JsonNull)
    }) })
    out["unresolved"] = JsonArray(rendered.unresolved.map { JsonPrimitive(it) })
    out["orphans"] = JsonArray(rendered.orphans.map { JsonPrimitive(it) })
    out["incomplete"] = JsonPrimitive(rendered.incomplete)
    out["state"] = JsonObject(rendered.state.mapValues { summary.value(it.value) })
    if (merged != null) out["statements"] = JsonArray(Regex("^([A-Za-z_\$][A-Za-z0-9_]*) =", RegexOption.MULTILINE).findAll(merged).map { JsonPrimitive(it.groupValues[1]) }.toList())
    return JsonObject(out)
  }

  private fun compare(label: String, expected: JsonObject, actual: JsonObject) {
    val problems = ArrayList<String>()
    fun same(a: JsonElement?, b: JsonElement?): Boolean = when {
      a is JsonObject && b is JsonObject -> a.keys == b.keys && a.keys.all { same(a[it], b[it]) }
      a is JsonArray && b is JsonArray -> a.size == b.size && a.indices.all { same(a[it], b[it]) }
      a is JsonPrimitive && b is JsonPrimitive -> if (a.isString || b.isString) a.isString == b.isString && a.content == b.content else (a.content.toDoubleOrNull() ?: a.content) == (b.content.toDoubleOrNull() ?: b.content)
      else -> a == b
    }
    if ("root" in expected && !same(expected["root"], actual["root"])) problems += "root:\n  expected ${expected["root"]}\n  actual   ${actual["root"]}"
    expected["errors"]?.jsonArray?.let { exp ->
      val e = exp.map { it.jsonObject }.map { (it["code"] as JsonPrimitive).content to (it["statementId"] as? JsonPrimitive)?.content }.sortedBy { it.first + it.second }
      val a = actual["errors"]!!.jsonArray.map { it.jsonObject }.map { (it["code"] as JsonPrimitive).content to (it["statementId"] as? JsonPrimitive)?.content }
      // An entry without statementId matches any statement.
      val remaining = a.toMutableList()
      for ((code, sid) in e) {
        val i = remaining.indexOfFirst { it.first == code && (sid == null || it.second == sid) }
        if (i < 0) problems += "missing error $code on $sid; got $a" else remaining.removeAt(i)
      }
      if (remaining.isNotEmpty()) problems += "unexpected errors $remaining"
    }
    for (k in listOf("unresolved", "orphans")) expected[k]?.let { if (it.jsonArray.map { x -> (x as JsonPrimitive).content }.toSet() != actual[k]!!.jsonArray.map { x -> (x as JsonPrimitive).content }.toSet()) problems += "$k: expected $it actual ${actual[k]}" }
    expected["incomplete"]?.let { if (it != actual["incomplete"]) problems += "incomplete: expected $it actual ${actual["incomplete"]}" }
    expected["state"]?.let { if (!same(it, actual["state"])) problems += "state: expected $it actual ${actual["state"]}" }
    expected["statements"]?.let { if (it != actual["statements"]) problems += "statements: expected $it actual ${actual["statements"]}" }
    if (problems.isNotEmpty()) fail("$label\n" + problems.joinToString("\n"))
  }
}
