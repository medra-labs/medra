package dev.medra.app.ui.chat

import dev.medra.app.data.AskCard
import dev.medra.app.data.AskCards
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.CardAnswer
import dev.medra.app.data.PlanChoice
import dev.medra.app.data.QuestionAnswer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The cards a tool puts to the person (services/src/medra/harness/asking.py), read from the server's log as the phone reads
 * it: a question card and a plan arrive as `ask` events with a `kind`, their answers as `answered` events, and the turn
 * keeps both in order, so a conversation opened again shows them answered.
 */
class AskCardsTest {
  private fun line(type: String, body: String) = "data: " + JsonObject(mapOf("seq" to JsonPrimitive(1), "type" to JsonPrimitive(type), "text" to JsonPrimitive(body), "parent" to JsonPrimitive("r1"))).toString()

  private val questions = """{"id":"ask_q","kind":"questions","title":"¿Qué quieres que sea?","detail":"","recommended":"(Recomendado)","previews":false,
    "questions":[{"header":"Tipo","question":"¿Qué quieres que sea?","multiSelect":false,"options":[{"label":"Seguir episodios","description":"Marca los vistos.","recommended":true},{"label":"Quiz","description":"Preguntas."}]},
    {"header":"Serie","question":"¿Qué series?","multiSelect":true,"options":[{"label":"Naruto","description":""},{"label":"Shippuden","description":""}]}]}"""
  private val plan = """{"id":"ask_p","kind":"plan","title":"Naruto","detail":"Sigue episodios.","name":"Naruto","plan":"Sigue episodios.\nGuarda los vistos.","assumed":["Solo Naruto y Shippuden."]}"""

  private fun ask(body: String) = AssistantClient.event(line("ask", body)) as AssistantEvent.Ask

  @Test
  fun aQuestionCardIsReadWithItsOptionsAndItsMark() {
    val card = ask(questions).card as AskCard.Questions
    assertEquals(listOf("Tipo", "Serie"), card.questions.map { it.header })
    assertTrue(card.questions[0].options[0].recommended && !card.questions[0].options[1].recommended)
    assertTrue(card.questions[1].multiSelect)
    assertEquals("(Recomendado)", card.mark)
    // The notification of a question while away says what it asks, from the same event.
    assertEquals("¿Qué quieres que sea?", ask(questions).title)
  }

  @Test
  fun aPermissionQuestionHasNoCard() {
    assertNull(ask("""{"id":"ask_1","title":"Crear una app","detail":"agua"}""").card)
  }

  @Test
  fun aPlanIsReadWithWhatItDecidedAlone() {
    val card = ask(plan).card as AskCard.Plan
    assertEquals("Naruto", card.name)
    assertEquals("Sigue episodios.\nGuarda los vistos.", card.plan)
    assertEquals(listOf("Solo Naruto y Shippuden."), card.assumed)
  }

  @Test
  fun anAnswerGoesToTheServerAndComesBackTheSame() {
    val answer = CardAnswer.Questions(listOf(QuestionAnswer("Tipo", listOf("Quiz")), QuestionAnswer("Serie", emptyList(), "Boruto")), yourWay = false)
    val back = AskCards.answer(ask(questions).card!!, AskCards.json(answer))
    assertEquals(answer, back)
    val planned = CardAnswer.Plan(PlanChoice.Replan, "Otro plan", "más corto")
    assertEquals(planned, AskCards.answer(ask(plan).card!!, Json.parseToJsonElement(AskCards.json(planned).toString()).jsonObject))
  }

  @Test
  fun aTurnKeepsItsCardsInOrderAndTheStepThatAskedGoesOn() {
    var turn = ChatTurn("hazme una app de Naruto")
    turn = turnAfter(turn, AssistantEvent.Status("Haciendo una app"))
    turn = turnAfter(turn, AssistantEvent.Status("Mirando tus notas", nested = true))
    turn = turnAfter(turn, ask(questions))
    assertEquals(1, turn.exchanges.size)
    assertTrue(turn.exchanges[0].pending)
    // The step that runs the planner still runs, and nothing says "Making the answer" while the card waits.
    assertEquals(StepState.Working, turn.steps.last().state)
    val waiting = progressOf(turn)
    assertNull(waiting.line)
    assertFalse(waiting.makingAnswer)
    // The log read again does not add the card twice.
    assertEquals(1, turnAfter(turn, ask(questions)).exchanges.size)
    val answered = AssistantClient.event(line("answered", """{"id":"ask_q","kind":"questions","allow":true,"answer":{"answers":[{"header":"Tipo","chosen":["Quiz"]}],"your_way":true}}""")) as AssistantEvent.Answered
    turn = turnAfter(turn, answered)
    assertEquals(CardAnswer.Questions(listOf(QuestionAnswer("Tipo", listOf("Quiz"))), yourWay = true), turn.exchanges[0].answer)
    turn = turnAfter(turn, ask(plan))
    assertEquals(listOf("ask_q", "ask_p"), turn.exchanges.map { it.id })
    turn = turn.copy(exchanges = exchangesAnswered(turn.exchanges, "ask_p", CardAnswer.Plan(PlanChoice.BuildSteps, "Sigue episodios.")))
    assertTrue(showsEachStep(turn))
  }

  @Test
  fun aCardWithNoAnswerInTimeOrAStoppedTurnIsNotWaitingAnyMore() {
    var turn = turnAfter(ChatTurn("hola"), ask(plan))
    val none = AssistantClient.event(line("answered", """{"id":"ask_p","kind":"plan","allow":false,"answer":null}""")) as AssistantEvent.Answered
    assertTrue(turnAfter(turn, none).exchanges[0].unanswered)
    turn = turn.settled()
    assertFalse(turn.exchanges[0].pending)
  }

  @Test
  fun thePicksMakeTheAnswer() {
    val card = ask(questions).card as AskCard.Questions
    val flow = QuestionFlow(card.questions)
    flow.pick(0, "Quiz")
    flow.toggleOther(1)
    flow.write(1, "Boruto ")
    val answer = flow.answer(yourWay = false)
    assertEquals(listOf(QuestionAnswer("Tipo", listOf("Quiz")), QuestionAnswer("Serie", emptyList(), "Boruto")), answer.answers)
    assertEquals("Quiz · Boruto", answerLine(QuestionAnswer("Tipo", listOf("Quiz"), "Boruto")))
  }
}
