package dev.medra.app.phone

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The registry of add-ons and the four actions that reach it: the table an agent sees must be the one the phone has. */
class HomeAddonsTest {
  private fun obj(vararg p: Pair<String, String>) = JsonObject(p.associate { it.first to JsonPrimitive(it.second) })

  @Test
  fun `the four actions are the server's`() {
    assertEquals(setOf("home_find", "home_place", "home_move", "home_remove"), AddonKind.entries.map { it.wire }.toSet())
    assertNull(AddonKind.of("alarm"))
  }

  @Test
  fun `every add-on has its own id and is found by it`() {
    val ids = HomeAddons.placers.map { it.id }
    assertEquals(ids.size, ids.toSet().size)
    assertEquals(setOf("piece:clock", "piece:text", "piece:counter", "image", "widget"), ids.toSet())
    for (id in ids) assertEquals(id, HomeAddons.find(id)?.id)
    assertNull(HomeAddons.find("piece:nothing"))
  }

  @Test
  fun `only placing something that asks the person needs Medra in front`() {
    for (k in AddonKind.entries) {
      val front = PhoneAction(k.wire, JsonObject(mapOf("addon" to JsonPrimitive("widget"), "params" to obj("app" to "Spotify"))), "").needsFront
      assertEquals(k.name, k == AddonKind.Place, front)
    }
    fun place(addon: String, vararg p: Pair<String, String>) = PhoneAction("home_place", JsonObject(mapOf("addon" to JsonPrimitive(addon), "params" to obj(*p))), "")
    assertFalse(place("image", "url" to "https://example.org/a.jpg").needsFront)
    assertTrue("picking photos asks the person on screen", place("image", "source" to "pick").needsFront)
    assertFalse(PhoneAction("home_place", obj("addon" to "piece:counter"), "").needsFront)
    assertTrue(PhoneAction("alarm", obj(), "").needsFront)
  }

  @Test
  fun `the pieces an agent can place are the generic kinds the picker has, minus none that need a file it does not have`() {
    val pieces = HomeAddons.placers.filterIsInstance<PiecePlacer>().map { it.id.removePrefix("piece:") }.toSet()
    assertEquals(agentPieces, pieces)
  }
}
