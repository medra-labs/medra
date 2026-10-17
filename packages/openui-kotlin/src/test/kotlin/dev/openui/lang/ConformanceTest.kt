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

  @TestFactory fun state() = cases("state").map { dir -> DynamicTest.dynamicTest("state/${dir.name}") { checkInteractive(dir) } }

  @TestFactory fun actions() = cases("actions").map { dir -> DynamicTest.dynamicTest("actions/${dir.name}") { checkInteractive(dir) } }

  private fun area(name: String) = cases(name).map { dir -> DynamicTest.dynamicTest("$name/${dir.name}") { check(dir) } }

  private fun check(dir: File) {
    val expected = Json.parseToJsonElement(File(dir, "expected.json").readText()).jsonObject
    val streamed = run(dir, streaming = true)
    compare(dir.name + " (streamed)", expected, streamed)
    if (dir.name.contains("-roundtrip-")) roundTrip(dir)
    if (File(dir, "chunks.json").exists()) {
      val joined = Json.parseToJsonElement(File(dir, "chunks.json").readText()).jsonArray.joinToString("") { (it as JsonPrimitive).content }
      compare(dir.name + " (batch)", expected, evaluate(joined, null))
    }
  }

  /** `*-roundtrip-*` cases serialize the rendered tree, parse it again and expect the same root. */
  private fun roundTrip(dir: File) {
    val program = OpenUiParser.parse(File(dir, "input.oui").readText(), library)
    val rendered = program.render()
    val text = Serializer.serialize(rendered.root ?: fail("no root to serialize"), library)
    val again = OpenUiParser.parse(text, library)
    val a = program.summary().tree(rendered.root)
    val b = again.summary().tree(again.render().root)
    if (a != b) fail("round trip changed the tree\n  text: $text\n  before: $a\n  after:  $b")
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

  // ── level 2: validation and interactions ────────────────────────────────

  private fun checkInteractive(dir: File) {
    val validation = File(dir, "validation.json")
    if (validation.exists()) {
      for (c in Json.parseToJsonElement(validation.readText()).jsonObject["cases"]!!.jsonArray.map { it.jsonObject }) {
        @Suppress("UNCHECKED_CAST")
        val rules = fromJson(c["rules"]!!) as Map<String, Any?>
        val value = fromJson(c["value"]!!)
        val valid = (c["valid"] as JsonPrimitive).content.toBoolean()
        if (Validation.isValid(rules, value) != valid) fail("rules $rules on $value: expected valid=$valid")
      }
      return
    }
    check(dir)
    val file = File(dir, "interactions.json")
    if (file.exists()) replay(dir, Json.parseToJsonElement(file.text()).jsonObject)
  }

  private fun File.text() = readText()

  private fun fromJson(j: JsonElement): Any? =
    when (j) {
      is JsonNull -> null
      is JsonPrimitive -> if (j.isString) j.content else j.content.toBooleanStrictOrNull() ?: j.content.toDouble()
      is JsonArray -> j.map { fromJson(it) }
      is JsonObject -> LinkedHashMap<String, Any?>().also { m -> j.forEach { (k, v) -> m[k] = fromJson(v) } }
    }

  private fun toJson(v: Any?): JsonElement =
    when (v) {
      null -> JsonNull
      is String -> JsonPrimitive(v)
      is Boolean -> JsonPrimitive(v)
      is Double -> JsonPrimitive(if (v == Math.floor(v)) v.toLong() else v)
      is List<*> -> JsonArray(v.map(::toJson))
      is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> k.toString() to toJson(x) })
      else -> JsonNull
    }

  private fun replay(dir: File, spec: JsonObject) {
    val tools = HashMap<String, Any?>()
    val runtime = Runtime(functions)
    runtime.tools = Tools { name, _ -> if (name in tools) ToolResult.Ok(tools[name]) else null }
    val session = Session(library, runtime)
    session.push(File(dir, "input.oui").readText())
    val steps = spec["interactions"]!!.jsonArray.map { it.jsonObject }
    // Tool interactions before the first user interaction apply before the program mounts.
    val firstUser = steps.indexOfFirst { "tool" !in it }.let { if (it < 0) steps.size else it }
    steps.take(firstUser).forEach { tools[(it["tool"] as JsonPrimitive).content] = fromJson(it["result"]!!) }
    session.end()
    for (s in steps.drop(firstUser)) {
      when {
        "tool" in s -> tools[(s["tool"] as JsonPrimitive).content] = fromJson(s["result"]!!)
        "click" in s -> session.click((s["click"] as JsonPrimitive).content)
        "type" in s -> s["type"]!!.jsonArray.let { session.type((it[0] as JsonPrimitive).content, (it[1] as JsonPrimitive).content) }
      }
    }
    val expected = spec["expected"]!!.jsonObject
    val problems = ArrayList<String>()
    expected["events"]?.jsonArray?.let { exp ->
      val actual = session.events
      if (exp.size != actual.size) problems += "events: expected ${exp.size}, got ${actual.size}: ${actual.map { it.type + ":" + it.humanFriendlyMessage }}"
      else exp.forEachIndexed { i, e ->
        val ev = e.jsonObject
        val a = actual[i]
        val aj = JsonObject(mapOf(
          "type" to JsonPrimitive(a.type), "humanFriendlyMessage" to JsonPrimitive(a.humanFriendlyMessage),
          "params" to toJson(a.params), "formName" to toJson(a.formName), "formState" to toJson(a.formState),
        ))
        for ((k, v) in ev) {
          val got = aj[k]
          if (!jsonSame(v, got)) problems += "event $i $k: expected $v actual $got"
        }
      }
    }
    expected["state"]?.jsonObject?.forEach { (k, v) -> if (!jsonSame(v, toJson(runtime.state[k]))) problems += "state $k: expected $v actual ${toJson(runtime.state[k])}" }
    expected["toolCalls"]?.jsonArray?.let { exp ->
      val calls = session.toolCalls.fold(ArrayList<ToolCall>()) { acc, c -> if (acc.lastOrNull() != c) acc += c; acc }
      val e = exp.map { it.jsonObject }
      if (e.size != calls.size) problems += "toolCalls: expected ${e.size}, got ${calls.size}: $calls"
      else e.forEachIndexed { i, x -> if (!jsonSame(x["args"], toJson(calls[i].args)) || (x["tool"] as JsonPrimitive).content != calls[i].tool) problems += "toolCall $i: expected $x actual ${calls[i]}" }
    }
    if (problems.isNotEmpty()) fail(dir.name + " (interactions)\n" + problems.joinToString("\n"))
  }

  private fun jsonSame(a: JsonElement?, b: JsonElement?): Boolean = when {
    (a == null || a is JsonNull) && (b == null || b is JsonNull) -> true
    a is JsonObject && b is JsonObject -> a.keys == b.keys && a.keys.all { jsonSame(a[it], b[it]) }
    a is JsonArray && b is JsonArray -> a.size == b.size && a.indices.all { jsonSame(a[it], b[it]) }
    a is JsonPrimitive && b is JsonPrimitive -> if (a.isString || b.isString) a.isString == b.isString && a.content == b.content else (a.content.toDoubleOrNull() ?: a.content) == (b.content.toDoubleOrNull() ?: b.content)
    else -> false
  }
}
