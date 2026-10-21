package dev.medra.app.ui.render

import dev.medra.app.contract.Better
import dev.medra.app.contract.ColumnKind
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The same table of cases as the contract's figures.test.ts, so the phone reads a cell as the web and the backend do. */
class FiguresTest {
  private val cases = Json.parseToJsonElement(File("../../../packages/contract/fixtures/figures.json").readText()).jsonObject

  private fun strings(a: JsonArray) = a.map { it.jsonPrimitive.content }

  private fun numbers(a: JsonArray) = a.map { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.double }

  private fun kind(s: String) = ColumnKind.entries.first { it.name.lowercase() == s }

  private fun better(s: String) = if (s == "more") Better.More else Better.Less

  private fun near(name: String, expect: List<Double?>, got: List<Double?>) {
    assertEquals(name, expect.size, got.size)
    expect.forEachIndexed { i, e -> if (e == null) assertNull(name, got[i]) else assertEquals("$name [$i]", e, got[i]!!, 1e-3) }
  }

  @Test
  fun readsTheNumberInACell() {
    for (c in cases["read"]!!.jsonArray) {
      val (text, n) = c.jsonArray
      assertEquals(text.jsonPrimitive.content, (n as? JsonPrimitive)?.takeIf { it !is JsonNull }?.double, readFigure(text.jsonPrimitive.content))
    }
  }

  @Test
  fun tellsAFigureFromWords() {
    for (c in cases["figure"]!!.jsonArray) {
      val (text, yes) = c.jsonArray
      assertEquals(text.jsonPrimitive.content, yes.jsonPrimitive.boolean, isFigure(text.jsonPrimitive.content))
    }
  }

  @Test
  fun everyKindOfColumnComesFromTheModelOrTheCells() {
    for (c in cases["kinds"]!!.jsonArray.map { it.jsonObject }) {
      val rows = c["rows"]!!.jsonArray.map { strings(it.jsonArray) }
      val kinds = (c["kinds"] as? JsonArray)?.let { strings(it).map(::kind) }
      assertEquals(c["name"]!!.jsonPrimitive.content, strings(c["expect"]!!.jsonArray).map(::kind), columnKinds(c["columns"]!!.jsonPrimitive.int, rows, kinds))
    }
  }

  @Test
  fun barsAreAShareOfTheLargest() {
    for (c in cases["bars"]!!.jsonArray.map { it.jsonObject }) near("bars", numbers(c["expect"]!!.jsonArray), barShares(strings(c["cells"]!!.jsonArray)))
  }

  @Test
  fun aScaleColumnRunsFromWorseToBetter() {
    for (c in cases["scale"]!!.jsonArray.map { it.jsonObject }) near("scale", numbers(c["expect"]!!.jsonArray), scaleShares(strings(c["cells"]!!.jsonArray), better(c["better"]!!.jsonPrimitive.content)))
  }

  @Test
  fun aComparisonRowBecomesBarsOrStaysWords() {
    for (c in cases["compare"]!!.jsonArray.map { it.jsonObject }) {
      val name = c["name"]!!.jsonPrimitive.content
      val got = compareBars(strings(c["values"]!!.jsonArray), better(c["better"]!!.jsonPrimitive.content), c["floor"]!!.jsonPrimitive.double)
      val expect = c["expect"] as? JsonArray
      if (expect == null) { assertNull(name, got); continue }
      near(name, expect.map { it.jsonObject["width"]!!.jsonPrimitive.double }, got!!.map { it.width })
      near(name, expect.map { it.jsonObject["score"]!!.jsonPrimitive.double }, got.map { it.score })
    }
  }

  @Test
  fun aComparisonRowIsFiguresOrWords() {
    for (c in cases["rows"]!!.jsonArray.map { it.jsonObject }) {
      val name = c["name"]!!.jsonPrimitive.content
      val got = compareRow(strings(c["values"]!!.jsonArray), (c["best"] as? JsonPrimitive)?.int, (c["better"] as? JsonPrimitive)?.content?.let(::better))
      val expect = c["expect"] as? JsonObject
      if (expect == null) { assertNull(name, got); continue }
      assertEquals(name, FigureRow(better(expect["better"]!!.jsonPrimitive.content), strings(expect["figures"]!!.jsonArray), strings(expect["notes"]!!.jsonArray)), got)
    }
  }
}
