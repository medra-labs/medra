package dev.medra.app.ui.settings

import dev.medra.app.R
import dev.medra.app.data.AdaptingKind
import dev.medra.app.data.CHANGE_KINDS
import dev.medra.app.data.ChangesClient
import dev.medra.app.data.ChangesSource
import dev.medra.app.data.PieceChange
import dev.medra.app.data.WHO_CHOICES
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The Autonomía group: every kind and every choice has words, and what shows is what the server kept. */
@OptIn(ExperimentalCoroutinesApi::class)
class AutonomySettingsTest {
  private val dispatcher = StandardTestDispatcher()

  @Before fun setUp() = Dispatchers.setMain(dispatcher)

  @After fun tearDown() = Dispatchers.resetMain()

  private class Fake(var kept: Boolean = true) : ChangesSource {
    val kinds = CHANGE_KINDS.map { AdaptingKind(it, "propose") }.toMutableList()
    override suspend fun kinds() = kinds.toList()
    override suspend fun choose(kind: String, who: String?): AdaptingKind? = if (!kept) null else AdaptingKind(kind, who ?: "propose", source = "person").also { k -> kinds.replaceAll { if (it.kind == kind) k else it } }
    override suspend fun change(id: String): PieceChange? = null
    override suspend fun act(id: String, action: String): PieceChange? = null
  }

  @Test
  fun `every kind and every choice has its own words`() {
    assertEquals(CHANGE_KINDS.size, CHANGE_KINDS.map(::autonomyTitle).toSet().size)
    assertEquals(listOf(R.string.who_fixed, R.string.who_propose, R.string.who_adapt), WHO_CHOICES.map(::whoText))
    assertEquals(listOf(R.string.who_fixed_hint, R.string.who_propose_hint, R.string.who_adapt_hint), WHO_CHOICES.map(::whoHint))
  }

  @Test
  fun `the kinds show in Ajustes' order and an unknown one is left out`() {
    val sent = listOf(AdaptingKind("skill_edit", "adapt"), AdaptingKind("teams", "adapt"), AdaptingKind("new_agent", "fixed"))
    assertEquals(listOf("new_agent", "skill_edit"), orderedKinds(sent).map { it.kind })
  }

  @Test
  fun `a choice shows as the server kept it, and one it did not keep says so`() = runTest(dispatcher) {
    val fake = Fake()
    val model = AutonomyModel(fake)
    advanceUntilIdle()
    assertEquals(dev.medra.app.data.CHANGE_KINDS.size, model.state.value.kinds?.size)
    assertTrue(model.choose("new_agent", "adapt"))
    assertEquals("adapt", model.state.value.kinds?.first { it.kind == "new_agent" }?.who)
    fake.kept = false
    assertFalse(model.choose("new_skill", "fixed"))
    assertEquals("new_skill", model.state.value.failed)
    assertEquals("propose", model.state.value.kinds?.first { it.kind == "new_skill" }?.who)
  }

  @Test
  fun `the server's words are read and a choice is sent as it says`() {
    assertEquals("""{"kind":"new_agent","who":"adapt"}""", ChangesClient.chooseBody("new_agent", "adapt"))
    assertEquals("""{"kind":"new_agent","who":null}""", ChangesClient.chooseBody("new_agent", null))
    val change = ChangesClient.parse("""{"id": "ch1", "kind": "new_agent", "title": "Agente nuevo: Entrevistas", "state": "applied", "actions": ["undo"], "diff": {"added": ["Ayudas."]}, "extra": 1}""")
    assertEquals(listOf("undo"), change?.actions)
    assertEquals(listOf("Ayudas."), change?.diff?.added)
    assertNull(ChangesClient.parse("not json"))
  }
}
