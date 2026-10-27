package dev.medra.app.ui.chat

import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A turn that made an app, replayed from a recorded log (packages/contract/fixtures, written and checked by
 * services/tests/test_app_roles.py). Opening the conversation again reads the log from its start, so whatever point the
 * person comes back at, the turn must show what it showed live at that point: the make_app call with the planner's and the
 * builder's steps under it, the questions and the plan, and how it ended, a failure included. The table holds every kind
 * of log a phone meets: one where each role says where its work starts, and one recorded before roles did.
 */
class MakeAppReplayTest {
  private fun recorded(name: String): List<Pair<Long, AssistantEvent>> =
    File("../../../packages/contract/fixtures/$name").readLines().filter { it.isNotBlank() }.mapNotNull { AssistantClient.logged("data: $it")?.let { l -> l.seq to l.event } }

  /** Live: the phone reads each event as it comes. */
  private fun live(events: List<Pair<Long, AssistantEvent>>): List<ChatLog> {
    var log = ChatLog()
    return events.map { (seq, event) -> log = log.after(seq, event); log }
  }

  /** Opened again after [upTo] events: a new screen reads the log from its start, all at once. */
  private fun reopened(events: List<Pair<Long, AssistantEvent>>, upTo: Int): ChatLog =
    events.take(upTo).fold(ChatLog()) { log, (seq, event) -> log.after(seq, event) }

  /** What a turn shows of its work, without the screen object read from its text (drawn again from it either way). */
  private fun shown(log: ChatLog) = log.turns.map { listOf(it.said, it.text, it.working, it.status, it.steps, it.exchanges, progressOf(it)) }

  private val kinds =listOf("make_app_roles.jsonl", "make_app_before_roles.jsonl")

  @Test
  fun reopeningAtAnyPointShowsWhatTheTurnShowedLiveThere() {
    for (kind in kinds) {
      val events = recorded(kind)
      val seen = live(events)
      for (k in 1..events.size) {
        val back = shown(reopened(events, k))
        assertEquals("$kind reopened after event $k", shown(seen[k - 1]), back)
        // Once a role has said anything, the call that holds its work is there, at every point after.
        val nestedSoFar = events.take(k).any { (_, e) -> e is AssistantEvent.Status && e.nested }
        if (nestedSoFar) assertTrue("$kind after event $k has no call", reopened(events, k).turns.single().steps.any { it.roles.isNotEmpty() && it.children.isNotEmpty() })
      }
    }
  }

  @Test
  fun theCallHoldsBothRolesQuestionsAndPlanAndShowsThatTheBuilderRanOutOfSteps() {
    for (kind in kinds) {
      val turn = reopened(recorded(kind), Int.MAX_VALUE).turns.single()
      assertFalse(kind, turn.working)
      val call = turn.steps.single()
      assertEquals(kind, "Haciendo una app", call.label)
      assertEquals(kind, 2, call.roles.size)
      // The failure is the call's, with its reason, and nothing inside it still runs.
      assertEquals(kind, StepState.Error, call.state)
      assertEquals(kind, "steps", call.why)
      assertTrue(kind, call.children.none { it.state == StepState.Working })
      assertTrue(kind, call.children.any { it.label == "Escribiendo el plan" } && call.children.any { it.label in setOf("Comprobando la app", "Comprobando que funciona") })
      assertEquals(kind, listOf("questions", "plan"), turn.exchanges.map { if (it.card is dev.medra.app.data.AskCard.Plan) "plan" else "questions" })
      assertTrue(kind, turn.exchanges.all { it.answer != null })
      // Where it shows: the compartment above the words holds the failed call, in the call's own words when the log has them.
      val words = turn.calls.lastOrNull()?.line ?: call.label
      assertEquals(kind, listOf(call.copy(label = words)), progressOf(turn).steps)
    }
  }

  @Test
  fun aRoleReadFromAPointAfterItsCallStillHangsOnACallOfItsOwn() {
    // A log read from after the call's status line (or a call whose step was closed) still gets the call, from the role's start.
    val steps = stepsAfterRoleStart(stepsSettled(stepsAfterStatus(emptyList(), "Mirando tus notas")), "r2", "r1", "Haciendo una app")
    val after = stepsAfterWorkEnd(stepsAfterRunStatus(steps, "r2", "Empezando la app"), "r2", ok = false, said = "", why = "timeout")
    assertEquals(listOf("Mirando tus notas", "Haciendo una app"), after.map { it.label })
    assertEquals(StepState.Error, after[1].state)
    assertEquals("timeout", after[1].why)
    assertEquals(listOf("Empezando la app"), after[1].children.map { it.label })
  }

  @Test
  fun aPlanTheyDidNotApproveEndsTheCallWithoutAFailure() {
    var steps = stepsAfterStatus(emptyList(), "Haciendo una app")
    steps = stepsAfterRoleStart(steps, "r2", "r1", "Haciendo una app")
    steps = stepsAfterRunStatus(steps, "r2", "Escribiendo el plan")
    steps = stepsAfterWorkEnd(steps, "r2", ok = false, said = "")
    assertEquals(StepState.Working, steps.single().state)
    assertEquals(StepState.Done, stepsSettled(steps).single().state)
  }
}
