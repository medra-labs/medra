package dev.medra.app.ui.chat

import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.Helper
import dev.medra.app.settings.AvatarState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Agents working together and steering, as the log tells them: another agent's block nests where its run does, its
 * steps go under it, it ends with what it said, and what the person said to steer the turn is kept with the turn.
 */
class AgentWorkTest {
  private val planner = Helper("planner", "Planner", "calendar-clock")
  private val study = Helper("study", "Study", "graduation-cap")

  private fun log(vararg lines: String): List<AssistantEvent> = lines.mapNotNull { AssistantClient.event("data: $it") }

  /** The events of a turn where Medra hands the week to Planner, which asks Study, as the server writes them. */
  private val handOff = log(
    """{"seq": 2, "type": "status", "text": "Pidiendo ayuda a otro agente", "run": "r1"}""",
    """{"seq": 3, "type": "work_start", "text": "{\"agent\": \"planner\", \"name\": \"Planner\", \"icon\": \"calendar-clock\", \"by\": \"general\", \"title\": \"Organizar tu semana\", \"task\": \"Organiza la semana de esta persona (hoy es lunes)\"}", "run": "r2", "parent": "r1"}""",
    """{"seq": 4, "type": "status", "text": "Mirando tus notas", "run": "r2", "parent": "r1"}""",
    """{"seq": 5, "type": "status", "text": "Pidiendo ayuda a otro agente", "run": "r2", "parent": "r1"}""",
    """{"seq": 6, "type": "work_start", "text": "{\"agent\": \"study\", \"name\": \"Study\", \"icon\": \"graduation-cap\", \"by\": \"planner\", \"task\": \"Temas\"}", "run": "r3", "parent": "r2"}""",
    """{"seq": 7, "type": "status", "text": "Leyendo una nota", "run": "r3", "parent": "r2"}""",
    """{"seq": 8, "type": "work_end", "text": "{\"agent\": \"study\", \"ok\": true, \"said\": \"Joins el martes.\"}", "run": "r3", "parent": "r2"}""",
    """{"seq": 9, "type": "work_end", "text": "{\"agent\": \"planner\", \"ok\": true, \"said\": \"Martes: joins.\"}", "run": "r2", "parent": "r1"}""",
  )

  @Test
  fun theLogsNewEventsAreRead() {
    val start = handOff[1] as AssistantEvent.WorkStart
    // The person reads the title the caller gave the task, not the task as it was written for the other agent.
    assertEquals(AssistantEvent.WorkStart("r2", "r1", planner, "Organizar tu semana"), start)
    // A log from before titles shows its task.
    assertEquals("Temas", (handOff[4] as AssistantEvent.WorkStart).title)
    assertEquals(AssistantEvent.WorkEnd("r3", ok = true, said = "Joins el martes."), handOff[6])
    assertEquals(AssistantEvent.Steer("mañanas libres", "s1"), AssistantClient.event("""data: {"seq": 9, "type": "steer", "text": "{\"id\": \"s1\", \"text\": \"mañanas libres\"}", "run": "r1"}"""))
    assertEquals(AssistantEvent.SteerRead(listOf("s1")), AssistantClient.event("""data: {"seq": 10, "type": "steer_read", "text": "{\"ids\": [\"s1\"]}", "run": "r2", "parent": "r1"}"""))
    assertEquals(AssistantEvent.SteerRemoved("s2"), AssistantClient.event("""data: {"seq": 11, "type": "steer_removed", "text": "{\"id\": \"s2\"}", "run": "r1"}"""))
    assertEquals(AssistantEvent.Nudges(listOf("Mañanas", "Tardes")), AssistantClient.event("""data: {"seq": 9, "type": "nudges", "text": "{\"options\": [\"Mañanas\", \"\", \"Tardes\"]}", "run": "r1"}"""))
    // The app maker's roles end without an agent: read, and they change no agent's block.
    val maker = AssistantClient.event("""data: {"seq": 9, "type": "work_end", "text": "{\"ok\": true, \"role\": \"builder\"}", "run": "r9", "parent": "r1"}""")
    assertEquals(AssistantEvent.WorkEnd("r9", ok = true, role = "builder"), maker)
  }

  @Test
  fun aHelpersBlockNestsWhereItsRunDoesAndEndsWithWhatItSaid() {
    var turn = ChatTurn("pídele a Planner que me organice la semana")
    val seen = ArrayList<ChatTurn>()
    handOff.forEach { turn = turnAfter(turn, it); seen += turn }
    // The call that handed the week over became Planner's block.
    assertEquals(1, turn.steps.size)
    val block = turn.steps.single()
    assertEquals(planner, block.helper)
    assertEquals("r2", block.run)
    assertEquals(StepState.Done, block.state)
    assertEquals("Martes: joins.", block.said)
    // Planner's own step, and the call to Study, which became Study's block one level in.
    assertEquals(listOf("Mirando tus notas", "Temas"), block.children.map { it.label })
    val inner = block.children.last()
    assertEquals(study, inner.helper)
    assertEquals("Joins el martes.", inner.said)
    assertEquals(listOf("Leyendo una nota"), inner.children.map { it.label })
    // While Study worked, it was the one speaking.
    assertEquals(study, speaking(seen[5].steps)?.helper)
    assertEquals(planner, speaking(seen[3].steps)?.helper)
    assertNull(speaking(turn.steps))
  }

  @Test
  fun whileAHelperWorksItsBlockSaysWhatRunsNotTheStatusLine() {
    var turn = ChatTurn("la semana")
    handOff.take(3).forEach { turn = turnAfter(turn, it) }
    val progress = progressOf(turn)
    assertNull(progress.line)
    assertEquals(false, progress.makingAnswer)
    assertEquals(listOf(planner), progress.helpers.map { it.helper })
    assertEquals("Mirando tus notas", helperLine(progress.helpers.single()))
    assertEquals(AvatarState.Working, helperAvatar(progress.helpers.single()))
    // Done: the block stays out of the compartment, which keeps Medra's own steps.
    turn = turnAfter(turnAfter(turn, handOff[7]), AssistantEvent.Status("Escribiendo"))
    turn = turnAfter(turn, AssistantEvent.Done("Tu semana."))
    val done = progressOf(turn)
    assertEquals(listOf("Escribiendo"), done.steps.map { it.label })
    assertEquals("Martes: joins.", helperLine(done.helpers.single()))
  }

  @Test
  fun aHelperThatCouldNotFinishGreysAndSaysSo() {
    var turn = ChatTurn("la semana")
    handOff.take(3).forEach { turn = turnAfter(turn, it) }
    turn = turnAfter(turn, AssistantEvent.WorkEnd("r2", ok = false))
    val block = turn.steps.single()
    assertEquals(StepState.Error, block.state)
    assertEquals(AvatarState.Blocked, helperAvatar(block))
    assertEquals(StepState.Error, block.children.single().state)
  }

  @Test
  fun aHelperWithNoCallRunningGetsABlockOfItsOwn() {
    val steps = stepsAfterWorkStart(stepsSettled(stepsAfterStatus(emptyList(), "Leyendo")), "r2", "r1", planner, "Organiza la semana")
    assertEquals(listOf("Leyendo", "Organiza la semana"), steps.map { it.label })
    assertEquals(planner, steps.last().helper)
  }

  @Test
  fun steersAreKeptWithTheTurnAndNudgesGoWhenItEnds() {
    var turn = ChatTurn("la semana")
    turn = turnAfter(turn, AssistantEvent.Nudges(listOf("Mañanas", "Tardes")))
    turn = turnAfter(turn, AssistantEvent.Steer("Mañanas", "s1"))
    assertEquals(listOf(SteerLine("Mañanas", "s1")), turn.steers)
    assertEquals(listOf("Mañanas", "Tardes"), turn.nudges)
    turn = turnAfter(turn, AssistantEvent.SteerRead(listOf("s1")))
    turn = turnAfter(turn, AssistantEvent.Done("Hecho."))
    assertEquals(listOf(SteerLine("Mañanas", "s1", read = true)), turn.steers)
    assertTrue(turn.nudges.isEmpty())
    // A nudge offered after the end is not shown.
    assertTrue(turnAfter(turn, AssistantEvent.Nudges(listOf("x"))).nudges.isEmpty())
  }

  @Test
  fun reopeningTheConversationReadsTheSteerBackInItsTurn() {
    val events = log(
      """{"seq": 1, "type": "message", "text": "la semana", "run": "r1"}""",
      """{"seq": 2, "type": "delta", "text": "Lunes gimnasio", "run": "r1"}""",
      """{"seq": 3, "type": "steer", "text": "{\"text\": \"deja las mañanas libres\"}", "run": "r1"}""",
      """{"seq": 4, "type": "retry", "text": "", "run": "r1"}""",
      """{"seq": 5, "type": "done", "text": "Mañanas libres: tardes de estudio.", "run": "r1"}""",
      """{"seq": 6, "type": "message", "text": "gracias", "run": "r2"}""",
      """{"seq": 7, "type": "done", "text": "De nada.", "run": "r2"}""",
    )
    var chat = ChatLog()
    events.forEachIndexed { i, e -> chat = chat.after(i + 1L, e) }
    // A line from before lines had ids was read where it happened: it never waits again.
    assertEquals(listOf(SteerLine("deja las mañanas libres", read = true)), chat.turns[0].steers)
    assertEquals("Mañanas libres: tardes de estudio.", chat.turns[0].text)
    assertTrue(chat.turns[1].steers.isEmpty())
  }
}
