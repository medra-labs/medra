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
  fun `only placing a widget needs Medra in front`() {
    for (k in AddonKind.entries) {
      val front = PhoneAction(k.wire, obj("addon" to "widget"), "").needsFront
      assertEquals(k.name, k == AddonKind.Place, front)
    }
    assertFalse(PhoneAction("home_place", obj("addon" to "image"), "").needsFront)
    assertFalse(PhoneAction("home_place", obj("addon" to "piece:counter"), "").needsFront)
    assertTrue(PhoneAction("alarm", obj(), "").needsFront)
  }

  @Test
  fun `the pieces an agent can place are the generic kinds the picker has, minus none that need a file it does not have`() {
    val pieces = HomeAddons.placers.filterIsInstance<PiecePlacer>().map { it.id.removePrefix("piece:") }.toSet()
    assertEquals(agentPieces, pieces)
  }
}
