package dev.medra.app.ui.chat

import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.AssistantEvent.Ask
import dev.medra.app.data.AssistantEvent.Delta
import dev.medra.app.data.AssistantEvent.Done
import dev.medra.app.data.AssistantEvent.Status
import dev.medra.app.data.MedraApp
import dev.medra.app.data.ReplySplit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A turn folded through whole streams, as the backend sends them (services/src/medra/harness/loop.py): after every event
 * the same step shows in one place at most. The doubled "Reading…" came from a step allowed through a question: the
 * backend's status for it repeats the question's title, and both the answered question and the status line showed it.
 */
class TurnStateTest {
  /** The turn as the view model keeps it: the reducer, and the words split out of the text as `show` does. */
  private fun fold(events: List<AssistantEvent>, answers: Map<Int, Boolean> = emptyMap()): List<ChatTurn> {
    var turn = ChatTurn("hola")
    val seen = ArrayList<ChatTurn>()
    events.forEachIndexed { i, event ->
      turn = turnAfter(turn, event)
      val parts = ReplySplit.of(turn.text)
      turn = turn.copy(before = parts.before, after = parts.after)
      answers[i]?.let { turn = turn.answeredWith(if (it) dev.medra.app.data.AskReply.Once else dev.medra.app.data.AskReply.No) }
      seen += turn
    }
    return seen
  }

  /** Every place a turn says what it did or does: the status line, the answered question, the steps above the words. */
  private fun said(turn: ChatTurn): List<String> {
    val p = progressOf(turn)
    return listOfNotNull(p.line, if (p.makingAnswer) "Making the answer…" else null, turn.answered?.title ?: turn.asking?.title) + p.steps.map { it.label }
  }

  private fun assertOncePerTurn(turns: List<ChatTurn>) {
    turns.forEachIndexed { i, turn ->
      val labels = said(turn)
      assertEquals("after event $i the turn says ${labels}", labels.distinct(), labels)
      // While it works, one line at most shimmers.
      val p = progressOf(turn)
      assertTrue("after event $i two lines shimmer", listOf(p.line != null || p.makingAnswer, p.proposalRunning).count { it } <= 1)
    }
  }

  @Test
  fun aStatusThenWordsThenDoneShowsTheStatusOnce() {
    val turns = fold(listOf(Status("Reading notes"), Delta("Tienes "), Delta("tres notas."), Done("Tienes tres notas.")))
    assertOncePerTurn(turns)
    assertEquals("Reading notes", progressOf(turns[0]).line)
    assertFalse(progressOf(turns[0]).makingAnswer)
    // Done: the line is gone and the step sits in the compartment, once.
    val done = progressOf(turns.last())
    assertNull(done.line)
    assertEquals(listOf("Reading notes"), done.steps.map { it.label })
  }

  @Test
  fun severalStatusesShowOnlyTheOneRunning() {
    val turns = fold(listOf(Status("Reading notes"), Status("Looking at the weather"), Status("Looking at the weather"), Delta("Llueve."), Done("Llueve.")))
    assertOncePerTurn(turns)
    assertEquals("Looking at the weather", progressOf(turns[1]).line)
    assertEquals(emptyList<ChatStep>(), progressOf(turns[1]).steps) // nothing sits above the words while it works
    assertEquals(listOf("Reading notes", "Looking at the weather"), progressOf(turns.last()).steps.map { it.label })
  }

  @Test
  fun beforeAnythingComesTheLineSaysTheAnswerIsBeingMade() {
    val turn = ChatTurn("hola")
    assertTrue(progressOf(turn).makingAnswer)
    assertFalse(progressOf(turnAfter(turn, Delta("Hola"))).let { it.makingAnswer && it.line != null })
  }

  @Test
  fun anAllowedStepShowsOnlyInItsAnsweredLine() {
    val ask = Ask("q1", "Reading a note", "name: Diario")
    // The question, the yes, the backend's status in the question's words, the answer.
    val turns = fold(listOf(Status("Listing notes"), ask, Status("Reading a note"), Delta("Ayer "), Delta("fuiste a correr."), Done("Ayer fuiste a correr.")), answers = mapOf(1 to true))
    assertOncePerTurn(turns)
    // Asked: no status line under the question, and the step before it is over.
    assertNull(progressOf(turns[1]).line)
    assertTrue(progressOf(turns[1]).proposalRunning)
    // Allowed and running: the answered line shimmers and no status line repeats it below.
    val running = progressOf(turns[2])
    assertTrue(running.proposalRunning)
    assertNull(running.line)
    assertFalse(running.makingAnswer)
    // Done: the compartment holds the step before the question; the allowed one stays in its own line.
    val done = progressOf(turns.last())
    assertFalse(done.proposalRunning)
    assertEquals(listOf("Listing notes"), done.steps.map { it.label })
  }

  @Test
  fun aStepAfterTheAllowedOneIsTheStatusLineAgain() {
    val turns = fold(listOf(Ask("q1", "Making an app", ""), Status("Making an app"), Status("Looking at the weather"), Done("Hecho.")), answers = mapOf(0 to true))
    assertOncePerTurn(turns)
    assertFalse(progressOf(turns[2]).proposalRunning)
    assertEquals("Looking at the weather", progressOf(turns[2]).line)
  }

  @Test
  fun twoCallsInOneRoundWithAQuestionShowOneLineAtATime() {
    // Jose's phone (363): "Reading an app" and "Reading a template" shone together. The model called two tools in one
    // round; the first ran (its status), the second asked. The first's status stayed under the allowed one, and both shimmered.
    val turns = fold(
      listOf(Status("Reading a template"), Ask("q1", "Reading an app", "app: agua"), Status("Reading an app"), Status("Looking at the weather"), Delta("Listo."), Done("Listo.")),
      answers = mapOf(1 to true),
    )
    assertOncePerTurn(turns)
    // While the question waits, the question is all there is: no status line beside it.
    val asking = progressOf(turns[1].copy(asking = Ask("q1", "Reading an app", ""), answered = null))
    assertNull(asking.line)
    assertFalse(asking.makingAnswer || asking.proposalRunning)
    // Allowed: one line shimmers, the answered question's; then the next call's status replaces it.
    assertTrue(progressOf(turns[2]).proposalRunning)
    assertNull(progressOf(turns[2]).line)
    assertFalse(progressOf(turns[3]).proposalRunning)
    assertEquals("Looking at the weather", progressOf(turns[3]).line)
  }

  @Test
  fun aRefusedQuestionLeavesTheAnswerToBeMade() {
    val turns = fold(listOf(Ask("q1", "Reading a note", ""), Delta("Vale."), Done("Vale.")), answers = mapOf(0 to false))
    assertOncePerTurn(turns)
    assertFalse(progressOf(turns[0]).proposalRunning)
    assertTrue(progressOf(turns[0]).makingAnswer)
  }

  @Test
  fun anAppMadeInTheTurnIsOneCardEvenWhenItIsChangedAfter() {
    val agua = MedraApp("agua", "Agua", "glass-water", "tracker", "Seguimiento")
    var turn = turnAfter(ChatTurn("hazme una app"), AssistantEvent.App(agua))
    turn = turnAfter(turn, AssistantEvent.App(agua.copy(name = "Agua diaria"), changed = true))
    assertEquals(listOf(ChatApp(agua.copy(name = "Agua diaria"), changed = false)), turn.apps)
    val other = MedraApp("pasos", "Pasos", "footprints", "tracker", "Seguimiento")
    assertEquals(listOf("agua", "pasos"), turnAfter(turn, AssistantEvent.App(other, changed = true)).apps.map { it.app.id })
  }

  @Test
  fun anAppCardIsKeptWithTheConversation() {
    val made = ChatApp(MedraApp("agua", "Agua", "glass-water", "tracker", "Seguimiento"), changed = true)
    val back = made.stored().chatApp()
    assertEquals(made.app.id, back.app.id)
    assertEquals(made.app.name, back.app.name)
    assertEquals(made.app.templateName, back.app.templateName)
    assertTrue(back.changed)
  }
}
