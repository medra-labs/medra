package dev.medra.app.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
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
 * The question card and the plan card drawn as the conversation draws them, at 360 dp: one question at a time with its
 * header as a step, a single answer moving on by itself, a summary before Send, and a plan short enough to scan with the
 * rest under "Show all". Once answered each card folds into one line that opens on a tap.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class AskCardsUiTest {
  @get:Rule val rule = createComposeRule()

  private val naruto = AskCard.Questions(
    listOf(
      CardQuestion("Tipo", "¿Qué quieres que sea?", listOf(CardOption("Seguir los episodios que llevo vistos de las dos series", "Marca los vistos.", recommended = true), CardOption("Quiz", "Preguntas sobre la serie."))),
      CardQuestion("Serie", "¿Qué series?", listOf(CardOption("Naruto"), CardOption("Shippuden")), multiSelect = true),
    ),
    mark = "(Recomendado)",
  )
  private val plan = AskCard.Plan(
    "Naruto",
    "Para qué: seguir los episodios.\nQué muestra:\n- Lo que llevas.\n- El siguiente episodio.\nQué guarda:\n- Los vistos.",
    listOf("Solo Naruto y Shippuden."),
  )

  private var exchange by mutableStateOf(Exchange("ask_1", naruto))
  private val sent = ArrayList<CardAnswer>()

  private fun show(card: AskCard, answer: CardAnswer? = null) {
    exchange = Exchange("ask_1", card, answer)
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

  private fun shows(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

  @Test
  fun oneQuestionAtATimeMovingOnByItselfToTheSummary() {
    show(naruto)
    // Only the first question shows; the headers are steps on top.
    assertTrue(shows("¿Qué quieres que sea?"))
    assertTrue(!shows("¿Qué series?"))
    listOf("Tipo", "Serie").forEach { rule.onNodeWithText(it).assertExists() }
    // The long label wraps whole, and the recommended option's line shows at rest, not every option's.
    rule.onNodeWithText("Seguir los episodios que llevo vistos de las dos series").assertExists()
    rule.onNodeWithText("Recommended · Marca los vistos.").assertExists()
    assertTrue(!shows("Preguntas sobre la serie."))
    tap("Quiz")
    // A single answer moves on to the next question.
    assertTrue(shows("¿Qué series?"))
    rule.onNodeWithText("Pick one or more").assertExists()
    tap("Naruto")
    tap("Shippuden")
    rule.onNode(hasText("Shippuden")).assertIsSelected()
    tap("Next")
    // The summary, then Send.
    rule.onNodeWithText("Naruto, Shippuden").assertExists()
    rule.onNodeWithText("Send").assertIsEnabled()
    tap("Send")
    assertEquals(CardAnswer.Questions(listOf(QuestionAnswer("Tipo", listOf("Quiz")), QuestionAnswer("Serie", listOf("Naruto", "Shippuden")))), sent.single())
    // Answered, it is one line, which opens to each question on a tap.
    rule.onNodeWithText("Tipo: Quiz · Serie: Naruto, Shippuden").assertExists()
    assertEquals(0, rule.onAllNodesWithText("Send").fetchSemanticsNodes().size)
    assertTrue(!shows("¿Qué series?"))
    tap("Tipo: Quiz")
    assertTrue(shows("¿Qué series?"))
  }

  @Test
  fun backAndTheStepsGoToAnyQuestion() {
    show(naruto)
    tap("Quiz")
    rule.onNodeWithContentDescription("Back").performClick()
    settle()
    assertTrue(shows("¿Qué quieres que sea?"))
    rule.onNode(hasText("Quiz")).assertIsSelected()
    // The steps go to any question. Next waits for an answer, so a question is never skipped (it used to land on the
    // summary with this one missing and a grey Send).
    tap("Serie")
    rule.onNodeWithText("Next").assertIsNotEnabled()
    tap("Naruto")
    tap("Next")
    rule.onNodeWithText("Summary").assertExists()
    rule.onNodeWithText("Send").assertIsEnabled()
    // A line of the summary goes back to its question.
    tap("Naruto")
    assertTrue(shows("¿Qué series?"))
  }

  @Test
  fun otherOpensATrayForTheirOwnWords() {
    show(naruto)
    tap("Other")
    rule.onNode(hasSetTextAction()).performTextInput("Un juego de memoria")
    settle()
    // Other does not move on by itself: Next does.
    tap("Next")
    tap("Other")
    rule.onNode(hasSetTextAction()).performTextInput("Boruto")
    settle()
    tap("Next")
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
    rule.onNodeWithText("Tipo: Quiz · Make it your way").assertExists()
  }

  @Test
  fun anAnsweredCardComesBackFolded() {
    show(naruto, CardAnswer.Questions(listOf(QuestionAnswer("Tipo", listOf("Quiz")), QuestionAnswer("Serie", listOf("Naruto")))))
    rule.onNodeWithText("Tipo: Quiz · Serie: Naruto").assertExists()
    assertTrue(!shows("¿Qué quieres que sea?"))
  }

  @Test
  fun thePlanIsShortWithTheRestUnderShowAll() {
    show(plan)
    rule.onNodeWithText("The plan").assertExists()
    rule.onNodeWithText("Seguir los episodios.").assertExists()
    rule.onNodeWithText("Lo que llevas").assertExists()
    assertTrue(!shows("Los vistos."))
    assertTrue(!shows("Solo Naruto y Shippuden."))
    tap("Show all")
    rule.onNodeWithText("Qué guarda").assertExists()
    assertTrue(shows("Solo Naruto y Shippuden."))
    rule.onNodeWithText("Make it").performClick()
    settle()
    assertEquals(CardAnswer.Plan(PlanChoice.Build, plan.plan), sent.single())
  }

  @Test
  fun thePlanCanBeEditedThenBuiltShowingEachStep() {
    show(plan)
    tap("Show all")
    tap("Edit the plan")
    rule.onNode(hasSetTextAction()).performTextReplacement("Para qué: seguir los episodios.\nCon un widget.")
    settle()
    tap("Done")
    assertTrue(shows("Con un widget."))
    tap("Make it and show me each step")
    assertEquals(CardAnswer.Plan(PlanChoice.BuildSteps, "Para qué: seguir los episodios.\nCon un widget."), sent.single())
    rule.onNodeWithText("The plan · Naruto · Make it and show me each step").assertExists()
    assertEquals(0, rule.onAllNodesWithText("Keep planning").fetchSemanticsNodes().size)
  }

  @Test
  fun keepPlanningAsksWhatToChangeAndSendsItBack() {
    show(plan)
    tap("Keep planning")
    rule.onNodeWithText("Send").assertIsNotEnabled()
    rule.onNode(hasSetTextAction()).performTextInput("Que tenga un quiz")
    settle()
    tap("Send")
    assertEquals(CardAnswer.Plan(PlanChoice.Replan, plan.plan, "Que tenga un quiz"), sent.single())
    rule.onNodeWithText("The plan · Naruto · Keep planning: Que tenga un quiz").assertExists()
  }

  @Test
  @Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
  fun inSpanishTheCardsSpeakSpanish() {
    show(plan)
    listOf("El plan", "Hazla", "Hazla y enséñame cada paso", "Sigue planeando", "Ver todo").forEach { rule.onNodeWithText(it).assertExists() }
    tap("Ver todo")
    listOf("Decidido por mi cuenta", "Editar el plan", "Ver menos").forEach { rule.onNodeWithText(it).assertExists() }
  }

  @Test
  @Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
  fun inSpanishTheQuestionsSpeakSpanish() {
    show(naruto)
    listOf("Siguiente", "Otro", "Hazla a tu manera", "Recomendado · Marca los vistos.").forEach { rule.onNodeWithText(it).assertExists() }
  }
}
