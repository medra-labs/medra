package dev.medra.app.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasSetTextAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.AskCard
import dev.medra.app.data.CardAnswer
import dev.medra.app.data.CardOption
import dev.medra.app.data.CardQuestion
import dev.medra.app.data.PlanChoice
import dev.medra.app.data.QuestionAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The question card and the plan card drawn as the conversation draws them, at 360 dp: what the person taps becomes the
 * answer the server gets, and once answered each card quiets into lines that say what was chosen.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class AskCardsUiTest {
  @get:Rule val rule = createComposeRule()

  private val naruto = AskCard.Questions(
    listOf(
      CardQuestion("Tipo", "¿Qué quieres que sea?", listOf(CardOption("Seguir episodios", "Marca los vistos.", recommended = true), CardOption("Quiz", "Preguntas sobre la serie."))),
      CardQuestion("Serie", "¿Qué series?", listOf(CardOption("Naruto"), CardOption("Shippuden")), multiSelect = true),
    ),
    mark = "(Recomendado)",
  )
  private val plan = AskCard.Plan("Naruto", "Sigue los episodios.\nGuarda los vistos.", listOf("Solo Naruto y Shippuden."))

  private var exchange by mutableStateOf(Exchange("ask_1", naruto))
  private val sent = ArrayList<CardAnswer>()

  private fun show(card: AskCard) {
    exchange = Exchange("ask_1", card)
    rule.mainClock.autoAdvance = false
    rule.setContent {
      MaterialTheme {
        ExchangeCard(exchange, { answer ->
          sent += answer
          exchange = exchange.copy(answer = answer)
        })
      }
    }
    settle()
  }

  private fun settle() = rule.mainClock.advanceTimeBy(2_000)

  private fun tap(text: String) {
    rule.onNodeWithText(text, substring = true).performClick()
    settle()
  }

  @Test
  fun choosingAndSendingGivesTheAnswerAndTheCardQuiets() {
    show(naruto)
    rule.onNodeWithText("Seguir episodios (Recomendado)").assertExists()
    // The recommended option's line shows before anything is tapped.
    rule.onNodeWithText("Marca los vistos.").assertExists()
    rule.onNodeWithText("Send").assertIsNotEnabled()
    tap("Quiz")
    rule.onNodeWithText("Preguntas sobre la serie.").assertExists()
    tap("Naruto")
    tap("Shippuden")
    rule.onNodeWithText("Send").assertIsEnabled()
    tap("Send")
    assertEquals(CardAnswer.Questions(listOf(QuestionAnswer("Tipo", listOf("Quiz")), QuestionAnswer("Serie", listOf("Naruto", "Shippuden")))), sent.single())
    rule.onNodeWithText("Naruto, Shippuden").assertExists()
    assertEquals(0, rule.onAllNodesWithText("Send").fetchSemanticsNodes().size)
  }

  @Test
  fun otherOpensATrayForTheirOwnWords() {
    show(naruto)
    rule.onAllNodesWithText("Other")[0].performClick()
    settle()
    rule.onNode(hasSetTextAction()).performTextInput("Un juego de memoria")
    settle()
    rule.onAllNodesWithText("Other")[1].performClick()
    settle()
    rule.onAllNodes(hasSetTextAction())[1].performTextInput("Boruto")
    settle()
    tap("Send")
    val answer = sent.single() as CardAnswer.Questions
    assertEquals(listOf(QuestionAnswer("Tipo", emptyList(), "Un juego de memoria"), QuestionAnswer("Serie", emptyList(), "Boruto")), answer.answers)
  }

  @Test
  fun makeItYourWaySendsWhatWasPickedAndLeavesTheRest() {
    show(naruto)
    tap("Quiz")
    tap("Make it your way")
    val answer = sent.single() as CardAnswer.Questions
    assertTrue(answer.yourWay)
    assertEquals(listOf(QuestionAnswer("Tipo", listOf("Quiz"))), answer.answers)
    rule.onNodeWithText("Make it your way").assertExists()
  }

  @Test
  fun thePlanCanBeEditedThenBuilt() {
    show(plan)
    rule.onNodeWithText("The plan").assertExists()
    rule.onNodeWithText("Solo Naruto y Shippuden.").assertExists()
    rule.onNode(hasSetTextAction()).performTextReplacement("Sigue los episodios.\nCon un widget.")
    settle()
    tap("Make it and show me each step")
    assertEquals(CardAnswer.Plan(PlanChoice.BuildSteps, "Sigue los episodios.\nCon un widget."), sent.single())
    rule.onNodeWithText("Make it and show me each step").assertExists()
    assertEquals(0, rule.onAllNodesWithText("Keep planning").fetchSemanticsNodes().size)
  }

  @Test
  fun keepPlanningAsksWhatToChangeAndSendsItBack() {
    show(plan)
    tap("Keep planning")
    rule.onNodeWithText("Send").assertIsNotEnabled()
    rule.onAllNodes(hasSetTextAction())[1].performTextInput("Que tenga un quiz")
    settle()
    tap("Send")
    assertEquals(CardAnswer.Plan(PlanChoice.Replan, plan.plan, "Que tenga un quiz"), sent.single())
    rule.onNodeWithText("Keep planning: Que tenga un quiz").assertExists()
  }

  @Test
  @Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
  fun inSpanishTheCardsSpeakSpanish() {
    show(plan)
    listOf("El plan", "Hazla", "Hazla y enséñame cada paso", "Sigue planeando", "Decidido por mi cuenta").forEach { rule.onNodeWithText(it).assertExists() }
  }
}
