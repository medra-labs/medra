package dev.medra.app.ui.learning

import dev.medra.app.data.Fact
import dev.medra.app.data.LearnerRow
import dev.medra.app.data.Learning
import dev.medra.app.data.LearningApi
import dev.medra.app.data.LearningClient
import dev.medra.app.data.AddOffer
import dev.medra.app.data.SignalRow
import dev.medra.app.data.SignalOff
import dev.medra.app.data.SignalsState
import dev.medra.app.learning.PhonePermission
import dev.medra.app.learning.SignalKind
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val OFFERS = """{"offers": [
  {"id": "morning", "kind": "morning", "title": "Resumen de la mañana", "what": "Una tarjeta corta", "needs": [], "signals": [], "permissions": []},
  {"id": "learn.sleep", "kind": "learner", "learner": "sleep", "title": "Aprender cuándo duermes", "what": "Por la pantalla", "needs": [{"permission": "usage_access", "label": "Acceso de uso"}], "signals": ["screen"], "permissions": ["usage_access"]},
  {"id": "signal.calendar", "kind": "signal", "title": "Tu calendario", "what": "Tus eventos", "needs": [{"permission": "read_calendar", "label": "Calendario"}], "signals": ["calendar"], "permissions": ["read_calendar"]}
]}"""

private const val LEARNING = """{"facts": [{"id": "sleep.window", "kind": "sleep", "text": "Sueles dormir de 23:30 a 07:10, unas 7 h 40", "from": "de 12 noches",
  "value": {"start": "23:30", "end": "07:10"}, "learned_value": {"start": "23:30", "end": "07:10"}, "confidence": 0.82, "sources": ["screen"], "evidence": 12,
  "first_seen": "2026-10-10T03:30:00+02:00", "last_seen": "2026-10-23T03:30:00+02:00", "corrected": false}],
  "forgotten": [], "forgotten_kinds": [], "learners": [{"name": "sleep", "on": true, "signals": ["screen"], "runs": true}], "note": "Lo que sé de ti"}"""

private class FakeApi : LearningApi {
  var offers = LearningClient.offersOf(OFFERS)!!
  var learning = LearningClient.json.decodeFromString<Learning>(LEARNING)
  val on = mutableSetOf<String>()
  val calls = mutableListOf<String>()
  var reachable = true

  override suspend fun offers() = offers.takeIf { reachable }
  override suspend fun accept(id: String): List<AddOffer>? {
    calls += "accept $id"
    if (!reachable) return null
    offers = offers.filterNot { it.id == id }
    return offers
  }
  override suspend fun dismiss(id: String): List<AddOffer>? { calls += "dismiss $id"; offers = offers.filterNot { it.id == id }; return offers }
  override suspend fun learning() = learning.takeIf { reachable }
  /** The remembered answer for turning each kind off, as `learning.<kind>.delete_on_off` keeps it. */
  val remembered = mutableMapOf<String, Boolean>()
  override suspend fun signals() = SignalsState(true, SignalKind.entries.map { SignalRow(it.id, it.id in on, permission = it.permission.id, deleteOnOff = remembered[it.id]) }).takeIf { reachable }
  override suspend fun signalOff(kind: String, delete: Boolean?, remember: Boolean): SignalRow? {
    calls += "off $kind ${LearningClient.offBody(delete, remember)}"
    on -= kind
    if (remember && delete != null) remembered[kind] = delete
    return SignalRow(kind, false, deleteOnOff = remembered[kind])
  }
  override suspend fun forgetOffAnswer(kind: String): Boolean { calls += "forget answer $kind"; remembered -= kind; return true }
  override suspend fun setSignal(kind: String, on: Boolean): SignalRow? { calls += "signal $kind $on"; if (on) this.on += kind else this.on -= kind; return SignalRow(kind, on) }
  override suspend fun setLearner(name: String, on: Boolean): LearnerRow? { calls += "learner $name $on"; return LearnerRow(name, on) }
  override suspend fun correct(id: String, text: String): Fact? { calls += "correct $id $text"; return learning.facts.first { it.id == id }.copy(text = text, corrected = true) }
  override suspend fun forget(id: String): Boolean { calls += "forget $id"; learning = learning.copy(facts = learning.facts.filterNot { it.id == id }); return true }
  override suspend fun allow(id: String) = true
  override suspend fun forgetKind(kind: String): Boolean { calls += "forget kind $kind"; return true }
  override suspend fun allowKind(kind: String): Boolean { calls += "allow kind $kind"; return true }
}

@OptIn(ExperimentalCoroutinesApi::class)
class LearningViewModelTest {
  private val dispatcher = StandardTestDispatcher()

  @Before fun setUp() = Dispatchers.setMain(dispatcher)
  @After fun tearDown() = Dispatchers.resetMain()

  @Test
  fun `turning a signal off asks unless the answer was remembered, and sends what was answered`() = runTest(dispatcher) {
    // What turning off does, by what is remembered: nothing asks; a remembered answer just turns it off.
    val table = mapOf<Boolean?, SignalOff>(null to SignalOff.Ask, true to SignalOff.Send(true), false to SignalOff.Send(false))
    for ((kept, plan) in table) assertEquals("$kept", plan, SignalOff.of(SignalRow("screen", true, deleteOnOff = kept)))
    // The body for every answer: without one the server follows what it remembers, and only an answer is remembered.
    val bodies = listOf(
      Triple(null, false, """{"on":false}"""),
      Triple(null, true, """{"on":false}"""),
      Triple(true, false, """{"on":false,"delete":true}"""),
      Triple(false, false, """{"on":false,"delete":false}"""),
      Triple(true, true, """{"on":false,"delete":true,"remember":true}"""),
      Triple(false, true, """{"on":false,"delete":false,"remember":true}"""),
    )
    for ((delete, remember, body) in bodies) assertEquals("$delete $remember", body, LearningClient.offBody(delete, remember))

    val api = FakeApi()
    api.on += "screen"
    val model = LearningViewModel(api)
    advanceUntilIdle()
    model.signalOff(SignalKind.Screen, delete = true, remember = true)
    advanceUntilIdle()
    assertEquals("off screen {\"on\":false,\"delete\":true,\"remember\":true}", api.calls.last())
    assertEquals(true, model.state.value.signals!!.kinds.first { it.kind == "screen" }.deleteOnOff)
    assertFalse(model.state.value.failed)
    model.forgetOffAnswer(SignalKind.Screen)
    advanceUntilIdle()
    assertEquals(null, model.state.value.signals!!.kinds.first { it.kind == "screen" }.deleteOnOff)
  }

  @Test
  fun `the offers, the facts and the signals are read, and the collectors hear the signals`() = runTest(dispatcher) {
    val api = FakeApi()
    var heard: SignalsState? = null
    val model = LearningViewModel(api, collectors = { heard = it })
    advanceUntilIdle()
    val s = model.state.value
    assertEquals(listOf("morning", "learn.sleep", "signal.calendar"), s.offers!!.map { it.id })
    assertEquals("de 12 noches", s.facts.single().from)
    assertEquals(82, percent(s.facts.single().confidence))
    assertEquals(SignalKind.entries.size, heard!!.kinds.size)
  }

  // Every way of turning something on, and what it needs from Android. A kind of turning on that is missing here fails.
  @Test
  fun `nothing reaches the server while Android has not granted what it needs, for every kind of turning on`() = runTest(dispatcher) {
    val api = FakeApi()
    var granted = emptySet<PhonePermission>()
    val model = LearningViewModel(api, granted = { granted })
    advanceUntilIdle()
    val offers = model.state.value.offers!!
    val turns = mapOf(
      "offer morning" to model.accepting(offers.first { it.id == "morning" }),
      "offer learn.sleep" to model.accepting(offers.first { it.id == "learn.sleep" }),
      "offer signal.calendar" to model.accepting(offers.first { it.id == "signal.calendar" }),
      "signal location" to model.signalOn(SignalKind.Location),
      "learner sleep" to model.learnerOn("sleep"),
    )
    val needs = mapOf(
      "offer morning" to emptyList(),
      "offer learn.sleep" to listOf("usage_access"),
      "offer signal.calendar" to listOf("read_calendar"),
      "signal location" to listOf("background_location"),
      "learner sleep" to listOf("usage_access"),
    )
    assertEquals(needs.keys, turns.keys)
    for ((name, turn) in turns) {
      assertEquals(name, needs.getValue(name), turn.needs)
      api.calls.clear()
      granted = emptySet()
      val done = model.finish(turn)
      advanceUntilIdle()
      if (turn.needs.isEmpty()) {
        assertTrue(name, done.await())
        assertTrue(name, api.calls.isNotEmpty())
      } else {
        assertFalse(name, done.await())
        assertEquals(name, emptyList<String>(), api.calls)
        assertEquals(name, turn.needs, model.state.value.missing)
        // Granted, the same turn reaches the server.
        granted = PhonePermission.entries.toSet()
        assertTrue(name, model.finish(turn).also { advanceUntilIdle() }.await())
        assertTrue(name, api.calls.isNotEmpty())
        assertTrue(name, model.state.value.missing.isEmpty())
      }
    }
  }

  // Found on the emulator: "Cómo lees en Medra" switched on stayed off on the phone, because the phone still held the
  // features it read before the switch (signal.reading off) and gated the collector on them until the next reconnect.
  @Test
  fun `after every kind of turning on, the features are read again before the collectors hear the signals`() = runTest(dispatcher) {
    val api = FakeApi()
    val order = mutableListOf<String>()
    val model = LearningViewModel(api, collectors = { order += "collectors" }, features = { order += "features after ${api.calls.size} calls" }, granted = { PhonePermission.entries.toSet() })
    advanceUntilIdle()
    val offers = model.state.value.offers!!
    val turns = listOf(
      model.accepting(offers.first { it.id == "morning" }),
      model.accepting(offers.first { it.id == "learn.sleep" }),
      model.accepting(offers.first { it.id == "signal.calendar" }),
      model.signalOn(SignalKind.Reading),
      model.learnerOn("sleep"),
    )
    for (turn in turns) {
      api.calls.clear()
      order.clear()
      assertTrue(model.finish(turn).also { advanceUntilIdle() }.await())
      assertEquals(listOf("features after ${api.calls.size} calls", "collectors"), order)
    }
  }

  @Test
  fun `a server that does not take it says so and changes nothing`() = runTest(dispatcher) {
    val api = FakeApi()
    val model = LearningViewModel(api, granted = { PhonePermission.entries.toSet() })
    advanceUntilIdle()
    api.reachable = false
    val done = model.finish(model.accepting(model.state.value.offers!!.first()))
    advanceUntilIdle()
    assertFalse(done.await())
    assertTrue(model.state.value.failed)
  }

  @Test
  fun `a fact is corrected in place and forgotten only when its Undo is over`() = runTest(dispatcher) {
    val api = FakeApi()
    val model = LearningViewModel(api)
    advanceUntilIdle()
    val fact = model.state.value.facts.single()
    assertTrue(model.correct(fact, " Duermo de 00:00 a 08:00 "))
    assertEquals("Duermo de 00:00 a 08:00", model.state.value.facts.single().text)
    assertTrue(model.state.value.facts.single().corrected)
    model.hideFact(fact.id)
    assertTrue(model.state.value.facts.isEmpty())
    assertFalse(api.calls.any { it.startsWith("forget") })
    model.restoreFact(fact.id)
    assertEquals(1, model.state.value.facts.size)
    model.hideKind("sleep")
    assertTrue(model.state.value.facts.isEmpty())
    assertTrue(model.forgetKind("sleep"))
    assertTrue("forget kind sleep" in api.calls)
  }

  @Test
  fun `switching a signal or a learner off reaches the server at once`() = runTest(dispatcher) {
    val api = FakeApi()
    api.on += "screen"
    val model = LearningViewModel(api)
    advanceUntilIdle()
    model.signalOff(SignalKind.Screen)
    model.learnerOff("sleep")
    advanceUntilIdle()
    assertTrue("off screen {\"on\":false}" in api.calls)
    assertTrue("learner sleep false" in api.calls)
    assertFalse(model.state.value.signals!!.kinds.first { it.kind == "screen" }.on)
  }
}
