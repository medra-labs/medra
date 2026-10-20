package dev.medra.app.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.AssistantEvent.Done
import dev.medra.app.data.AssistantEvent.Status
import dev.medra.app.data.Helper
import dev.medra.app.data.ReplySplit
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A turn where Medra hands a task to Planner, drawn as in the app: Planner's block with its name shows while it works and
 * stays with what it said, its steps open under it, and the person steers the turn from beside the working line.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class AgentWorkUiTest {
  @get:Rule val rule = createComposeRule()

  private var turn by mutableStateOf(ChatTurn("pídele a Planner que me organice la semana"))
  private val steered = ArrayList<String>()
  private val planner = Helper("planner", "Planner", "calendar-clock")

  private fun settle() = rule.mainClock.advanceTimeBy(2_000)

  private fun show(steerable: Boolean = true) {
    rule.mainClock.autoAdvance = false
    rule.setContent {
      MaterialTheme {
        TurnView(
          turn,
          canRetry = true,
          onSay = {},
          onTap = {},
          onAnswer = {},
          onOffer = { _, _ -> },
          onRetry = {},
          onSteer = if (steerable) { line -> steered += line; rule.runOnIdle { } } else null,
        )
      }
    }
    settle()
  }

  private fun send(event: AssistantEvent) {
    rule.runOnUiThread {
      val next = turnAfter(turn, event)
      val parts = ReplySplit.of(next.text)
      turn = next.copy(before = parts.before, after = parts.after)
    }
    settle()
  }

  private fun countOf(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size

  private fun handOver() {
    send(Status("Pidiendo ayuda a otro agente"))
    send(AssistantEvent.WorkStart("r2", "r1", planner, "Organiza la semana"))
    send(Status("Mirando tus notas", nested = true, run = "r2"))
  }

  @Test
  fun thePlannersBlockShowsWhoWorksAndThenWhatItSaid() {
    show()
    handOver()
    rule.onNodeWithTag("helper-planner").assertExists()
    rule.onAllNodesWithText("Planner").assertCountEquals(1)
    // What Planner does now is said once, in its block, not again as the turn's status line.
    assertEquals(1, countOf("Mirando tus notas"))
    send(Status("Leyendo una nota", nested = true, run = "r2"))
    assertEquals(0, countOf("Mirando tus notas"))
    assertEquals(1, countOf("Leyendo una nota"))
    send(AssistantEvent.WorkEnd("r2", ok = true, said = "Lunes y miércoles estudio, martes gimnasio."))
    send(Status("Escribiendo"))
    send(Done("Aquí tienes tu semana."))
    rule.onNodeWithTag("helper-planner").assertExists()
    assertEquals(1, countOf("Lunes y miércoles estudio"))
    rule.onNodeWithText("Aquí tienes tu semana.").assertExists()
    // Its two steps open under it.
    assertEquals(0, countOf("Leyendo una nota"))
    rule.onNodeWithText("2 inside").performClick()
    settle()
    assertEquals(1, countOf("Leyendo una nota"))
    // Done, nothing can be steered.
    assertEquals(0, countOf("Steer"))
  }

  @Test
  fun aNudgeTheAgentOffersSteersWithATapAndShowsItWasChosen() {
    show()
    handOver()
    send(AssistantEvent.Nudges(listOf("Mañanas primero", "Deja el domingo")))
    rule.onNodeWithText("Mañanas primero").performClick()
    settle()
    assertEquals(listOf("Mañanas primero"), steered)
    // The server's steer comes back in the log: the line sits under the person's message and the chip is chosen.
    send(AssistantEvent.Steer("Mañanas primero"))
    rule.onNode(hasText("Mañanas primero") and isSelected()).assertExists()
    assertEquals(2, countOf("Mañanas primero"))
    // The line under the message is laid out whole, not squeezed against the edge.
    val line = rule.onAllNodesWithText("Mañanas primero").fetchSemanticsNodes().first { androidx.compose.ui.semantics.SemanticsProperties.Selected !in it.config }
    assertTrue("the steer line is ${line.size.width}px wide " + rule.onRoot(useUnmergedTree = true).printToString(), line.size.width > 100)
  }

  @Test
  fun steerOpensATrayInPlaceAndSendsTheLine() {
    show()
    handOver()
    rule.onNodeWithContentDescription("Steer").performClick()
    settle()
    rule.onNodeWithTag("steer-field").performTextInput("deja las mañanas libres")
    rule.onNodeWithContentDescription("Send").performClick()
    settle()
    assertEquals(listOf("deja las mañanas libres"), steered)
    // The tray folds back into the quiet control.
    rule.onNodeWithContentDescription("Steer").assertExists()
  }

  @Test
  fun aTurnThatCannotBeSteeredHasNoControl() {
    show(steerable = false)
    handOver()
    assertEquals(0, countOf("Steer"))
  }
}
