package dev.medra.app.ui.render

import dev.medra.app.contract.Contract
import dev.medra.app.contract.Piece
import dev.medra.app.contract.StatVariant
import java.io.File
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The same table of cases as the contract's looks.test.ts (fixtures/looks.json), so the phone draws a piece as the web does. */
class LooksTest {
  private val cases = Contract.json.parseToJsonElement(File("../../../packages/contract/fixtures/looks.json").readText()).jsonObject

  private fun piece(json: JsonElement): Piece = Contract.json.decodeFromJsonElement(Piece.serializer(), json)

  /** A stat in the fixture names only what the case needs; the contract requires a label. */
  private fun stat(json: JsonElement): Piece.Stat = piece(JsonObject(mapOf("type" to JsonPrimitive("stat"), "label" to JsonPrimitive("x")) + json.jsonObject)) as Piece.Stat

  private fun name(c: JsonElement) = c.jsonObject["name"]!!.jsonPrimitive.content

  private fun StatTrend.json() = mapOf(
    "lo" to scale.lo, "hi" to scale.hi, "zero" to scale.zero, "points" to points, "direction" to direction.name.lowercase(),
    "first" to first, "last" to last, "min" to min, "max" to max, "score" to score,
  )

  private fun StatMeasure.json(): Map<String, Any?> = mapOf(
    "variant" to variant.name.lowercase(), "share" to share, "goalAt" to goalAt, "score" to score, "deltaScore" to deltaScore,
    "bands" to bands?.map { mapOf("to" to it.to, "score" to it.score) }, "trend" to trend?.json(),
  )

  /** Checks only what [want] names, numbers to five places, as the contract's `close` does. */
  private fun close(got: Any?, want: JsonElement, at: String) {
    when (want) {
      is JsonNull -> assertNull(at, got)
      is JsonPrimitive -> when {
        want.isString -> assertEquals(at, want.content, got)
        want.booleanOrNull != null -> assertEquals(at, want.booleanOrNull, got)
        else -> assertEquals(at, want.doubleOrNull!!, (got as? Number)?.toDouble() ?: fail("$at: expected ${want.content}, got $got").let { 0.0 }, 1e-5)
      }
      is JsonArray -> {
        val list = got as? List<*> ?: return fail("$at: expected a list, got $got")
        assertEquals("$at size", want.size, list.size)
        want.forEachIndexed { i, w -> close(list[i], w, "$at[$i]") }
      }
      is JsonObject -> {
        val map = got as? Map<*, *> ?: return fail("$at: expected an object, got $got")
        want.forEach { (k, w) -> close(map[k], w, "$at.$k") }
      }
    }
  }

  @Test
  fun everyPieceTakesTheLookTheContractGivesIt() {
    for (c in cases["looks"]!!.jsonArray) {
      val o = c.jsonObject
      val want = o["expect"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }
      assertEquals(name(c), want, pieceLook(piece(o["piece"]!!)).names())
    }
  }

  @Test
  fun aStatIsDrawnAgainstItsGoalOrItsHistory() {
    for (c in cases["stats"]!!.jsonArray) close(statMeasure(stat(c.jsonObject["stat"]!!)).json(), c.jsonObject["expect"]!!, name(c))
  }

  @Test
  fun aBarsBandsRunEndToEndInOrder() {
    for (c in cases["stats"]!!.jsonArray) {
      val bands = statMeasure(stat(c.jsonObject["stat"]!!)).bands ?: continue
      assertEquals(name(c), 1.0, bands.last().to, 0.0)
      bands.forEachIndexed { i, b -> assertTrue(name(c), b.to > (bands.getOrNull(i - 1)?.to ?: 0.0)) }
    }
  }

  @Test
  fun statsDrawnTogetherTakeOneLook() {
    for (c in cases["groups"]!!.jsonArray) {
      val children = c.jsonObject["children"]!!.jsonArray.map(::piece)
      val got = statGroup(children)
      val want = c.jsonObject["expect"]!!
      if (want is JsonNull) { assertNull(name(c), got); continue }
      close(mapOf("variant" to got?.variant?.name?.lowercase(), "scale" to got?.scale?.let { mapOf("lo" to it.lo, "hi" to it.hi, "zero" to it.zero) }), want, name(c))
      // Every stat of the group draws in the look it shares.
      for (s in children.filterIsInstance<Piece.Stat>()) assertEquals(name(c), got!!.variant, statMeasure(s, got).variant)
    }
  }

  @Test
  fun theFallbackOrderIsTheContracts() {
    assertEquals(listOf(StatVariant.Ring, StatVariant.Bar, StatVariant.Trend, StatVariant.Plain), STAT_VARIANTS)
  }
}
