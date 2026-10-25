package dev.medra.app.ui.learning

import dev.medra.app.R
import dev.medra.app.data.About
import dev.medra.app.data.Acted
import dev.medra.app.data.AddOffer
import dev.medra.app.data.Decided
import dev.medra.app.data.ProposalBack
import dev.medra.app.data.Fact
import dev.medra.app.data.KnownItem
import dev.medra.app.data.KnownOrigin
import dev.medra.app.data.LearnerRow
import dev.medra.app.data.Learning
import dev.medra.app.data.LearningApi
import dev.medra.app.data.LearningClient
import dev.medra.app.data.SignalRow
import dev.medra.app.data.SignalsState
import dev.medra.app.settings.RemovalKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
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

// What `GET /memory/about` answers for an invented person with no facts yet: two places, one named and one waiting, a note
// line and the same note's line that no longer holds.
internal const val ABOUT = """{"sections": [
  {"id": "facts", "kind": "fact", "kinds": ["fact"], "title": "Lo que he aprendido", "items": [], "total": 0, "more": false},
  {"id": "places", "kind": "place", "kinds": ["place"], "title": "Lugares", "total": 2, "more": false, "items": [
    {"kind": "place", "id": "p1.0", "text": "Cafe Example", "origin": {"kind": "signal", "id": null, "agent": "places"}, "valid_from": "2026-10-20T09:00:00+02:00",
     "valid_until": null, "state": "learned", "actions": ["correct", "not_place", "forget"], "context": {"place": "p1", "group": 0, "status": "named", "visits": 5, "options": ["Cafe Example"],
     "asking": false, "choices": [{"ref": "ref-0", "name": "Cafe Example", "category": "cafe"}]}},
    {"kind": "place", "id": "p2.0", "text": "", "origin": {"kind": "signal", "id": null, "agent": "places"}, "valid_from": "2026-10-20T22:00:00+02:00",
     "valid_until": null, "state": "proposed", "actions": ["correct", "not_place", "forget"], "context": {"place": "p2", "group": 0, "status": "ask", "why": "home", "category": "home", "visits": 9, "options": [],
     "asking": true, "choices": [{"ref": "home", "name": "Casa", "category": "home"}]}}
  ]},
  {"id": "notes", "kind": "note", "kinds": ["note"], "title": "Tus notas", "total": 2, "more": false, "items": [
    {"kind": "note", "id": "study:aaaaaaaaaaaa", "text": "Studies in the evening", "origin": {"kind": "outside", "id": null, "agent": null}, "valid_from": "2026-10-19T08:00:00+02:00",
     "valid_until": null, "state": "holds", "actions": ["correct", "invalidate"], "context": {"note": "study", "group": "other", "group_title": "Otras notas", "line": "- Studies in the evening", "heading": false}},
    {"kind": "note", "id": "study:bbbbbbbbbbbb", "text": "Likes long blocks", "origin": {"kind": "person", "id": null, "agent": null}, "valid_from": "2026-10-18T08:00:00+02:00",
     "valid_until": "2026-10-21T08:00:00+02:00", "state": "invalidated", "actions": ["restore"], "context": {"note": "study", "group": "other", "line": "- Likes long blocks", "heading": false, "reason": "changed"}}
  ]}
]}"""

internal class AboutApi(var about: About? = LearningClient.json.decodeFromString<About>(ABOUT)) : LearningApi {
  val calls = mutableListOf<String>()
  /** What the server reads back after an action; by default, what a server that took it would. */
  var answer: (KnownItem, String) -> Acted? = { item, action ->
    Acted(item.copy(state = if (action == Known.RESTORE || action == Known.CORRECT) Known.HOLDS else Known.INVALIDATED))
  }

  /** What the server answers to a proposal's answer; by default, what a server that took it would. */
  var decided: (KnownItem, String, String?) -> Decided? = { item, answer, text ->
    if (answer == Known.REJECT) Decided(ProposalBack(item.id, "", "rejected"))
    else Decided(ProposalBack(item.id, "", "accepted", "- ${text ?: item.text}"), KnownItem(Known.NOTE, "Training:a", text ?: item.text, state = Known.HOLDS))
  }

  override suspend fun decide(item: KnownItem, answer: String, text: String?): Decided? { calls += "$answer ${item.id} ${text.orEmpty()}".trim(); return decided(item, answer, text) }
  override suspend fun about() = about
  override suspend fun act(item: KnownItem, action: String, text: String?, value: String?): Acted? { calls += listOfNotNull(action, item.kind, item.id, text, value).joinToString(" "); return answer(item, action) }
  override suspend fun offers() = emptyList<AddOffer>()
  override suspend fun accept(id: String) = emptyList<AddOffer>()
  override suspend fun dismiss(id: String) = emptyList<AddOffer>()
  override suspend fun learning() = Learning()
  override suspend fun signals() = SignalsState()
  override suspend fun setSignal(kind: String, on: Boolean) = SignalRow(kind, on)
  override suspend fun setLearner(name: String, on: Boolean) = LearnerRow(name, on)
  override suspend fun correct(id: String, text: String): Fact? = null
  override suspend fun forget(id: String) = true
  override suspend fun allow(id: String) = true
  override suspend fun forgetKind(kind: String) = true
  override suspend fun allowKind(kind: String) = true
}

@OptIn(ExperimentalCoroutinesApi::class)
class KnownTest {
  private val dispatcher = StandardTestDispatcher()

  @Before fun setUp() = Dispatchers.setMain(dispatcher)
  @After fun tearDown() = Dispatchers.resetMain()

  // Every kind the server sends × every action it knows: how the phone does it, or null when it does not.
  private val table: Map<Pair<String, String>, MemoryAction?> = mapOf(
    (Known.NOTE to Known.CORRECT) to MemoryAction.Edit(R.string.learning_correct, "pencil"),
    (Known.NOTE to Known.INVALIDATE) to MemoryAction.Remove(R.string.known_invalidate, "circle-slash", RemovalKind.KnownLine),
    (Known.NOTE to Known.RESTORE) to MemoryAction.Now(R.string.known_restore, "undo-2"),
    (Known.NOTE to Known.FORGET) to null,
    (Known.FACT to Known.CORRECT) to MemoryAction.Edit(R.string.learning_correct, "pencil"),
    (Known.FACT to Known.INVALIDATE) to null,
    (Known.FACT to Known.RESTORE) to MemoryAction.Now(R.string.known_restore, "undo-2"),
    (Known.FACT to Known.FORGET) to MemoryAction.Remove(R.string.learning_forget, "eraser", RemovalKind.Fact),
    (Known.PREFERENCE to Known.CORRECT) to MemoryAction.Elsewhere(R.string.known_change_preference, "sliders-horizontal"),
    (Known.PREFERENCE to Known.INVALIDATE) to null,
    (Known.PREFERENCE to Known.RESTORE) to MemoryAction.Now(R.string.known_restore, "undo-2"),
    (Known.PREFERENCE to Known.FORGET) to MemoryAction.Remove(R.string.learning_forget, "eraser", RemovalKind.Preference),
    *Known.ACTIONS.map { (Known.PROPOSED to it) to null }.toTypedArray(),
    *Known.ACTIONS.map { (Known.NOTE_PROPOSAL to it) to null }.toTypedArray(),
    // A place is named (one of its options is a tap of its own), said not to be a place, or forgotten with Undo.
    (Known.PLACE to Known.CORRECT) to MemoryAction.Edit(R.string.place_rename, "pencil"),
    (Known.PLACE to Known.NOT_PLACE) to MemoryAction.Now(R.string.place_not_a_place, "map-pin-off"),
    (Known.PLACE to Known.FORGET) to MemoryAction.Remove(R.string.learning_forget, "eraser", RemovalKind.Place),
    (Known.PLACE to Known.INVALIDATE) to null,
    (Known.PLACE to Known.RESTORE) to null,
    *listOf(Known.NOTE, Known.FACT, Known.PREFERENCE).map { (it to Known.NOT_PLACE) to null }.toTypedArray(),
    // A proposal for the notes is answered; nothing else is.
    (Known.NOTE_PROPOSAL to Known.ACCEPT) to MemoryAction.Decide(R.string.proposal_accept, "check", RemovalKind.ProposalAccepted, Known.ACCEPT),
    (Known.NOTE_PROPOSAL to Known.ACCEPT_EDITED) to MemoryAction.Edit(R.string.proposal_edit_accept, "pencil"),
    (Known.NOTE_PROPOSAL to Known.REJECT) to MemoryAction.Decide(R.string.proposal_reject, "x", RemovalKind.ProposalRejected, Known.REJECT),
    *Known.KINDS.filter { it != Known.NOTE_PROPOSAL }.flatMap { k -> Known.ANSWERS.map { (k to it) to null } }.toTypedArray(),
    // A dimension is a slider: moved, given back to what was learned, and a proposal of learning accepted or dismissed.
    (Known.DIMENSION to Known.CORRECT) to MemoryAction.Slide(R.string.dimension_move, "sliders-horizontal"),
    (Known.DIMENSION to Known.FORGET) to MemoryAction.Now(R.string.dimension_forget, "rotate-ccw"),
    (Known.DIMENSION to Known.ACCEPT) to MemoryAction.Now(R.string.proposal_accept, "check"),
    (Known.DIMENSION to Known.DISMISS) to MemoryAction.Now(R.string.dimension_dismiss, "x"),
    *listOf(Known.INVALIDATE, Known.RESTORE, Known.NOT_PLACE).map { (Known.DIMENSION to it) to null }.toTypedArray(),
    *Known.KINDS.filter { it != Known.DIMENSION }.map { (it to Known.DISMISS) to null }.toTypedArray(),
  )

  @Test
  fun `what the phone does with each action, over every kind and action`() {
    assertEquals(Known.KINDS.flatMap { k -> (Known.ACTIONS + Known.ANSWERS).map { k to it } }.toSet(), table.keys)
    table.forEach { (pair, expected) -> assertEquals("$pair", expected, memoryAction(pair.first, pair.second)) }
    // An action or a kind the phone does not know yet is not shown.
    assertNull(memoryAction(Known.NOTE, "delete"))
    assertNull(memoryAction("something_new", Known.CORRECT))
  }

  @Test
  fun `an item shows only what it offers now, in the server's order`() {
    val line = KnownItem(Known.NOTE, "n:1", "x", state = Known.HOLDS, actions = listOf(Known.CORRECT, Known.INVALIDATE, "something new"))
    assertEquals(listOf(Known.CORRECT, Known.INVALIDATE), actionsOf(line).map { it.first })
    assertEquals(emptyList<String>(), actionsOf(KnownItem(Known.PLACE, "p1.0", state = Known.WAITING)).map { it.first })
    assertEquals(listOf(Known.CORRECT, Known.NOT_PLACE, Known.FORGET), actionsOf(KnownItem(Known.PLACE, "p1.0", state = Known.WAITING, actions = listOf(Known.CORRECT, Known.NOT_PLACE, Known.FORGET))).map { it.first })
  }

  private fun proposal(op: String, line: String?, new: String?, untrusted: Boolean = false, conversation: String? = "c1", state: String = Known.WAITING) =
    KnownItem(
      Known.NOTE_PROPOSAL, "p-$op", new ?: line.orEmpty(),
      origin = KnownOrigin("conversation", conversation, "general"),
      validFrom = "2026-10-22T03:00:00+02:00",
      state = state,
      context = kotlinx.serialization.json.buildJsonObject {
        put("op", kotlinx.serialization.json.JsonPrimitive(op))
        put("note", kotlinx.serialization.json.JsonPrimitive("Training"))
        put("line", line?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
        put("new", new?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
        put("reason", kotlinx.serialization.json.JsonPrimitive("said in the conversation"))
        put("untrusted", kotlinx.serialization.json.JsonPrimitive(untrusted))
      },
    )

  @Test
  fun `each of the three ops of a proposal shows what it does, the old and the new line, and its answers`() {
    val add = proposalShown(proposal(Known.ADD, null, "Runs on Sundays"))!!
    assertEquals(ProposalShown(R.string.proposal_op_add, "Training", null, "Runs on Sundays", "said in the conversation", false, "c1", "general"), add)
    val update = proposalShown(proposal(Known.UPDATE, "Runs on Sundays", "Runs on Saturdays"))!!
    assertEquals(R.string.proposal_op_update to ("Runs on Sundays" to "Runs on Saturdays"), update.op to (update.old to update.new))
    val gone = proposalShown(proposal(Known.INVALIDATE, "Runs on Sundays", null, untrusted = true))!!
    assertEquals(R.string.proposal_op_invalidate to ("Runs on Sundays" to null), gone.op to (gone.old to gone.new))
    assertTrue(gone.untrusted)
    // Accept, edit and accept, reject; a line that no longer holds has nothing to edit.
    assertEquals(Known.ANSWERS, actionsOf(proposal(Known.ADD, null, "x")).map { it.first })
    assertEquals(Known.ANSWERS, actionsOf(proposal(Known.UPDATE, "x", "y")).map { it.first })
    assertEquals(listOf(Known.ACCEPT, Known.REJECT), actionsOf(proposal(Known.INVALIDATE, "x", null)).map { it.first })
    // Decided, or an op the phone does not know: no answers, and nothing shown for the unknown one.
    assertEquals(emptyList<String>(), answersOf(proposal(Known.ADD, null, "x", state = "accepted")))
    assertNull(proposalShown(proposal("merge", "x", "y")))
    assertNull(proposalShown(KnownItem(Known.NOTE, "n:1", "x")))
    // Without a conversation it does not open one.
    assertNull(proposalShown(proposal(Known.ADD, null, "x", conversation = null))!!.conversation)
  }

  @Test
  fun `an answer to a proposal is a success only when the note shows it`() {
    fun back(state: String, item: KnownItem?, applied: String? = null) = Decided(ProposalBack("p", "", state, applied), item)
    val holds = KnownItem(Known.NOTE, "Training:a", "Runs on Saturdays", state = Known.HOLDS)
    val gone = holds.copy(state = Known.INVALIDATED)
    assertTrue(decisionShows(Known.REJECT, Known.ADD, null, back("rejected", null)))
    assertFalse(decisionShows(Known.REJECT, Known.ADD, null, back("proposed", null)))
    assertTrue(decisionShows(Known.ACCEPT, Known.ADD, null, back("accepted", holds, "- Runs on Saturdays")))
    assertFalse(decisionShows(Known.ACCEPT, Known.ADD, null, back("accepted", null)))
    assertFalse(decisionShows(Known.ACCEPT, Known.UPDATE, null, back("proposed", holds)))
    // Edited: the note has the person's words.
    assertTrue(decisionShows(Known.ACCEPT, Known.UPDATE, "Runs on  Saturdays", back("accepted", holds, "- Runs on Saturdays")))
    assertFalse(decisionShows(Known.ACCEPT, Known.UPDATE, "Runs on Fridays", back("accepted", holds, "- Runs on Saturdays")))
    assertTrue(decisionShows(Known.ACCEPT, Known.INVALIDATE, null, back("accepted", gone)))
    assertFalse(decisionShows(Known.ACCEPT, Known.INVALIDATE, null, back("accepted", holds)))
  }

  @Test
  fun `a proposal answered is sent with the person's words and read back`() = runTest(dispatcher) {
    val api = AboutApi()
    val model = LearningViewModel(api)
    advanceUntilIdle()
    val item = proposal(Known.UPDATE, "Runs on Sundays", "Runs on Saturdays")
    var ok = false
    launch { ok = model.decide(item, Known.ACCEPT, "Runs on Fridays") }
    advanceUntilIdle()
    assertTrue(ok)
    assertEquals("accept p-update Runs on Fridays", api.calls.last())
    launch { ok = model.decide(item, Known.REJECT) }
    advanceUntilIdle()
    assertTrue(ok)
    assertFalse(model.state.value.failed)
    // Not reached: not a success, and the screen says so.
    api.decided = { _, _, _ -> null }
    launch { ok = model.decide(item, Known.ACCEPT) }
    advanceUntilIdle()
    assertFalse(ok)
    assertTrue(model.state.value.failed)
  }

  @Test
  fun `every origin says itself in words`() {
    val table = mapOf(
      KnownOrigin("person") to (R.string.known_origin_person to null),
      KnownOrigin("agent", agent = "Study") to (R.string.known_origin_agent to "Study"),
      KnownOrigin("agent") to (R.string.known_origin_agent_unnamed to null),
      KnownOrigin("conversation", "c1") to (R.string.known_origin_conversation to null),
      KnownOrigin("signal", agent = "sleep") to (R.string.known_origin_signal to null),
      KnownOrigin("proposal", "p1") to (R.string.known_origin_proposal to null),
      KnownOrigin("outside") to (R.string.known_origin_outside to null),
    )
    table.forEach { (origin, words) -> assertEquals(origin.kind, words, originWords(origin)) }
    assertNull(originWords(null))
  }

  @Test
  fun `a place says who named it, or why it waits`() {
    fun place(status: String?, text: String = "", category: String? = null) =
      KnownItem(Known.PLACE, "p.0", text, context = kotlinx.serialization.json.buildJsonObject {
        status?.let { put("status", kotlinx.serialization.json.JsonPrimitive(it)) }
        category?.let { put("category", kotlinx.serialization.json.JsonPrimitive(it)) }
      })
    assertEquals(R.string.place_named_by_you, placeStatus(place("confirmed", "Gym")))
    assertEquals(R.string.place_said_not_a_place, placeStatus(place("not_place")))
    assertEquals(R.string.place_named_by_medra, placeStatus(place("named", "Cafe")))
    assertEquals(R.string.place_asks, placeStatus(place("ask")))
    assertEquals(R.string.place_not_looked_up, placeStatus(place("unnamed")))
    assertNull(placeName(place("named", "Cafe")))
    assertEquals(R.string.place_home, placeName(place("ask", category = "home")))
    assertEquals(R.string.place_unnamed, placeName(place("unnamed")))
  }

  @Test
  fun `success is what the server read back, for every action`() {
    val holds = Acted(KnownItem(Known.FACT, "f", "I sleep late", state = Known.HOLDS))
    val gone = Acted(KnownItem(Known.FACT, "f", "I sleep late", state = Known.INVALIDATED))
    assertTrue(readBackShows(Known.CORRECT, Known.FACT, "I  sleep late ", holds))
    assertFalse(readBackShows(Known.CORRECT, Known.FACT, "I sleep early", holds))
    assertFalse(readBackShows(Known.CORRECT, Known.NOTE, "x", gone))
    assertTrue(readBackShows(Known.RESTORE, Known.NOTE, null, holds))
    assertFalse(readBackShows(Known.RESTORE, Known.NOTE, null, gone))
    assertTrue(readBackShows(Known.INVALIDATE, Known.NOTE, null, gone))
    assertFalse(readBackShows(Known.INVALIDATE, Known.NOTE, null, holds))
    assertTrue(readBackShows(Known.FORGET, Known.FACT, null, Acted(null)))
    // A place named in the person's words shows those words; said not to be a place, it holds as that.
    fun place(text: String, status: String, state: String = Known.HOLDS) = Acted(KnownItem(Known.PLACE, "p.0", text, state = state, context = kotlinx.serialization.json.buildJsonObject { put("status", kotlinx.serialization.json.JsonPrimitive(status)) }))
    assertTrue(readBackShows(Known.CORRECT, Known.PLACE, "My  gym", place("My gym", "confirmed")))
    assertFalse(readBackShows(Known.CORRECT, Known.PLACE, "My gym", place("Gym", "confirmed")))
    assertTrue(readBackShows(Known.CORRECT, Known.PLACE, null, place("Casa", "confirmed")))
    assertTrue(readBackShows(Known.NOT_PLACE, Known.PLACE, null, place("", "not_place")))
    assertFalse(readBackShows(Known.NOT_PLACE, Known.PLACE, null, place("", "ask", Known.WAITING)))
    assertTrue(readBackShows(Known.FORGET, Known.PLACE, null, Acted(null)))
    // A slider: the person's value, read back as the one that counts; a proposal no longer shown once answered.
    assertTrue(readBackShows(Known.CORRECT, Known.DIMENSION, null, dimension(Known.HOLDS, "0.3", "0.3", "person"), "0.30"))
    assertFalse(readBackShows(Known.CORRECT, Known.DIMENSION, null, dimension(Known.HOLDS, "0.3", "0.8", "profile"), "0.30"))
    assertFalse(readBackShows(Known.CORRECT, Known.DIMENSION, null, dimension(Known.LEARNED, null, "0.8", "learned"), "0.30"))
    assertTrue(readBackShows(Known.FORGET, Known.DIMENSION, null, dimension(Known.LEARNED, null, "0.8", "learned")))
    assertFalse(readBackShows(Known.FORGET, Known.DIMENSION, null, dimension(Known.HOLDS, "0.3", "0.3", "person")))
    assertTrue(readBackShows(Known.ACCEPT, Known.DIMENSION, null, dimension(Known.LEARNED, null, "0.9", "learned"), "p1"))
    assertFalse(readBackShows(Known.ACCEPT, Known.DIMENSION, null, dimension(Known.WAITING, null, null, null, proposal = "p1"), "p1"))
  }

  @Test
  fun `a place Medra asks about offers its choices, and one it named does not ask`() = runTest(dispatcher) {
    val api = AboutApi()
    val model = LearningViewModel(api)
    advanceUntilIdle()
    val (named, home) = model.state.value.known.first { it.id == "places" }.items
    assertFalse(placeAsks(named))
    assertEquals(listOf(PlaceChoice("ref-0", "Cafe Example")), placeChoices(named))
    assertTrue(placeAsks(home))
    assertEquals(listOf(PlaceChoice("home", "Casa")), placeChoices(home))
    assertEquals(emptyList<PlaceChoice>(), placeChoices(KnownItem(Known.NOTE, "n:1")))
    // Every answer goes as the server takes it: a choice by its ref, the person's own name, not a place, forgotten.
    api.answer = { item, action ->
      val status = when (action) { Known.NOT_PLACE -> "not_place"; else -> "confirmed" }
      if (action == Known.FORGET) Acted(null)
      else Acted(item.copy(text = if (action == Known.CORRECT) "Casa" else "", state = Known.HOLDS, context = kotlinx.serialization.json.buildJsonObject { put("status", kotlinx.serialization.json.JsonPrimitive(status)) }))
    }
    val answers = listOf(
      Triple(Known.CORRECT, null, "home") to "correct place p2.0 home",
      Triple(Known.CORRECT, "Casa", null) to "correct place p2.0 Casa",
      Triple(Known.NOT_PLACE, null, null) to "not_place place p2.0",
      Triple(Known.FORGET, null, null) to "forget place p2.0",
    )
    for ((sent, call) in answers) {
      var ok = false
      launch { ok = model.act(home, sent.first, sent.second, sent.third) }
      advanceUntilIdle()
      assertTrue(call, ok)
      assertEquals(call, api.calls.last())
    }
  }

  @Test
  fun `places and notes count as known, so the screen is not empty without facts`() = runTest(dispatcher) {
    val model = LearningViewModel(AboutApi())
    advanceUntilIdle()
    val s = model.state.value
    assertFalse(s.nothingKnown)
    assertEquals(listOf("p1.0", "p2.0"), s.known.first { it.id == "places" }.items.map { it.id })
    val (holding, history) = holdingAndHistory(s.known.first { it.id == "notes" }.items)
    assertEquals(listOf("study:aaaaaaaaaaaa"), holding.map { it.id })
    assertEquals(listOf("study:bbbbbbbbbbbb"), history.map { it.id })
    // With nothing in any section, it is empty; without the view, the facts alone decide.
    val empty = LearningViewModel(AboutApi(About(listOf())))
    advanceUntilIdle()
    assertTrue(empty.state.value.nothingKnown)
    val old = LearningViewModel(AboutApi(null))
    advanceUntilIdle()
    assertTrue(old.state.value.nothingKnown)
  }

  @Test
  fun `an action is sent, read back, and an item hidden for its Undo shows again once read`() = runTest(dispatcher) {
    val api = AboutApi()
    val model = LearningViewModel(api)
    advanceUntilIdle()
    val line = model.state.value.known.first { it.id == "notes" }.items.first()
    model.hideItem(line)
    assertTrue(model.state.value.known.first { it.id == "notes" }.items.none { it.key == line.key })
    var ok = false
    launch { ok = model.act(line, Known.INVALIDATE) }
    advanceUntilIdle()
    assertTrue(ok)
    assertEquals("invalidate note study:aaaaaaaaaaaa", api.calls.last())
    assertFalse(model.state.value.failed)
    assertTrue(line.key !in model.state.value.hiddenItems)
    // A server that took it but still shows the line as holding is not a success, and the screen says so.
    api.answer = { item, _ -> Acted(item) }
    launch { ok = model.act(line, Known.INVALIDATE) }
    advanceUntilIdle()
    assertFalse(ok)
    assertTrue(model.state.value.failed)
    // Not reached: not a success either.
    api.answer = { _, _ -> null }
    launch { ok = model.act(line, Known.CORRECT, "Studies at night") }
    advanceUntilIdle()
    assertFalse(ok)
  }
}

private fun dimension(state: String, person: String?, value: String?, source: String?, proposal: String? = null): Acted {
  val context = buildMap<String, kotlinx.serialization.json.JsonElement> {
    put("person", person?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
    put("value", value?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
    put("source", source?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
    proposal?.let { put("proposal", kotlinx.serialization.json.JsonObject(mapOf("id" to kotlinx.serialization.json.JsonPrimitive(it), "value" to kotlinx.serialization.json.JsonPrimitive(0.9)))) }
  }
  return Acted(KnownItem(Known.DIMENSION, "length", "Largo", state = state, context = kotlinx.serialization.json.JsonObject(context)))
}

/** What `GET /memory/about` sends for a dimension (services/src/medra/memory/view.py), read the way the slider shows it. */
class DimensionShownTest {
  private val item = LearningClient.json.decodeFromString<KnownItem>(
    """{"kind": "dimension", "id": "length", "text": "Largo de las respuestas", "origin": {"kind": "signal", "id": null, "agent": "form"},
       "valid_from": null, "valid_until": null, "state": "proposed", "actions": ["correct", "accept", "dismiss"],
       "context": {"dimension": "length", "source": "learned", "value": 0.7, "person": null, "learned": 0.7, "confidence": 0.81,
       "low": "Completas, con detalle", "high": "Cortas", "profile": null, "why": ["Pediste más corto 37 veces"],
       "contexts": [{"key": "device=phone", "where": "móvil", "value": 0.7, "learned": 0.95, "confidence": 0.8, "signals": 40.0},
                    {"key": "*", "where": "", "value": null, "learned": 0.9, "confidence": 0.8, "signals": 41.0}],
       "proposal": {"id": "p1", "value": 0.95, "from": 0.7, "key": "device=phone", "made": "2026-10-20T09:00:00+02:00", "where": "móvil"}}}"""
  )

  @Test
  fun `a dimension says where it stands, whose, why, where and what is proposed`() {
    val shown = dimensionShown(item)!!
    assertEquals(0.7, shown.value!!, 0.0)
    assertEquals("learned", shown.source)
    assertEquals(listOf("Pediste más corto 37 veces"), shown.why)
    assertEquals(listOf("móvil", ""), shown.contexts.map { it.where })
    assertNull(shown.contexts[1].value)
    assertEquals(DimensionProposal("p1", 0.95, 0.7, "móvil"), shown.proposal)
    assertEquals("Cortas" to 95, leaning(0.95, shown))
    assertEquals("Completas, con detalle" to 80, leaning(0.2, shown))
    assertNull(dimensionShown(KnownItem(Known.FACT, "x")))
    // The slider's buttons are its answers; moving it is the slider itself.
    assertEquals(listOf(Known.CORRECT, Known.ACCEPT, Known.DISMISS), actionsOf(item).map { it.first })
    assertTrue(actionsOf(item).first().second is MemoryAction.Slide)
  }

  @Test
  fun `a slider's value is sent with a point and two decimals in every language`() {
    val before = java.util.Locale.getDefault()
    try {
      java.util.Locale.setDefault(java.util.Locale.forLanguageTag("es-ES"))
      assertEquals("0.35", sliderValue(0.349f))
      assertEquals("1.00", sliderValue(1.4f))
    } finally {
      java.util.Locale.setDefault(before)
    }
  }
}
