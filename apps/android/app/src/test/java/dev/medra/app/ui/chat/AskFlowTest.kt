package dev.medra.app.ui.chat

import dev.medra.app.data.CardOption
import dev.medra.app.data.CardQuestion
import dev.medra.app.data.QuestionAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Going through a question card one question at a time, and making a plan short enough to scan, without drawing anything.
 */
class AskFlowTest {
  private val questions = listOf(
    CardQuestion("Contenido", "¿Qué hace?", listOf(CardOption("Seguir episodios", recommended = true), CardOption("Quiz"))),
    CardQuestion("Serie", "¿Qué series?", listOf(CardOption("Naruto"), CardOption("Shippuden")), multiSelect = true),
    CardQuestion("Relleno", "¿El relleno?", listOf(CardOption("Aparte"), CardOption("Igual"))),
  )

  @Test
  fun aSingleAnswerMovesOnAndSeveralDoNot() {
    val flow = QuestionFlow(questions)
    assertTrue(flow.hasSummary)
    assertEquals(3, flow.lastStep)
    assertTrue(flow.pick(0, "Quiz"))
    flow.next()
    assertFalse(flow.pick(1, "Naruto"))
    assertFalse(flow.pick(1, "Shippuden"))
    assertEquals(listOf("Naruto", "Shippuden"), flow.chosen(1))
    flow.pick(1, "Naruto")
    assertEquals(listOf("Shippuden"), flow.chosen(1))
    flow.next()
    // The last question still moves on: to the summary.
    assertTrue(flow.pick(2, "Aparte"))
    flow.next()
    assertTrue(flow.onSummary)
    assertTrue(flow.allAnswered)
    flow.back()
    assertEquals(2, flow.step)
    flow.goTo(0)
    assertEquals(0, flow.step)
    flow.back()
    assertEquals(0, flow.step)
  }

  @Test
  fun oneQuestionHasNoSummaryAndDoesNotMoveOn() {
    val flow = QuestionFlow(questions.take(1))
    assertFalse(flow.hasSummary)
    assertEquals(0, flow.lastStep)
    assertFalse(flow.pick(0, "Quiz"))
    flow.next()
    assertEquals(0, flow.step)
  }

  @Test
  fun otherStandsForTheChipsInASingleAnswer() {
    val flow = QuestionFlow(questions)
    flow.pick(0, "Quiz")
    flow.toggleOther(0)
    assertTrue(flow.chosen(0).isEmpty())
    assertFalse(flow.answered(0))
    flow.write(0, "  Un juego  ")
    assertTrue(flow.answered(0))
    flow.pick(1, "Naruto")
    flow.toggleOther(1)
    flow.write(1, "Boruto")
    assertEquals(listOf("Naruto"), flow.chosen(1))
    val answer = flow.answer(yourWay = true)
    assertTrue(answer.yourWay)
    assertEquals(listOf(QuestionAnswer("Contenido", emptyList(), "Un juego"), QuestionAnswer("Serie", listOf("Naruto"), "Boruto")), answer.answers)
    // Closing the tray drops its words from the answer.
    flow.toggleOther(1)
    assertEquals(QuestionAnswer("Serie", listOf("Naruto")), flow.answer(false).answers[1])
  }

  @Test
  fun theAnswersFoldIntoOneLine() {
    assertEquals(
      "Contenido: Seguir episodios · Serie: Naruto, Shippuden · Relleno: Boruto",
      answersLine(listOf(QuestionAnswer("Contenido", listOf("Seguir episodios")), QuestionAnswer("Serie", listOf("Naruto", "Shippuden")), QuestionAnswer("Relleno", emptyList(), "Boruto"))),
    )
  }

  private val sectioned = """
    Para qué: llevar los episodios de Naruto que ya has visto. Sin relleno.
    Qué muestra:
    - Arriba, cuánto llevas: episodios vistos y tu racha.
    - El siguiente episodio que te toca, con su número.
    - La lista por arcos.
    - Un mes con los días en que viste algo.
    - Un buscador.
    - Un botón aleatorio.
    Aspecto: oscuro con naranja. Cabecera con nubes.
    Qué guarda:
    - Los episodios vistos.
    Decisiones:
    - Los 720 episodios vienen ya en la app.
  """.trimIndent()

  @Test
  fun aSectionedPlanShowsItsPurposeLookAndFivePoints() {
    val digest = planDigest(sectioned, 5)
    assertEquals("Llevar los episodios de Naruto que ya has visto.", digest.summary)
    assertEquals("Oscuro con naranja.", digest.look)
    assertEquals(5, digest.points.size)
    assertEquals("Arriba, cuánto llevas", digest.points[0])
    assertEquals("El siguiente episodio que te toca", digest.points[1])
    assertTrue(digest.more)
    assertEquals(listOf(PlanPart.Purpose, PlanPart.Shows, PlanPart.Look, PlanPart.Keeps, PlanPart.Decisions), digest.sections.map { it.kind })
  }

  @Test
  fun aPlanOfScreenLinesMakesThemThePoints() {
    val plan = "Para qué: una app de Naruto.\nPantalla de inicio: tu episodio actual.\nEpisodios: por arcos.\nLook: dark and orange.\nGuarda: lo visto."
    val digest = planDigest(plan, 5)
    assertEquals("Una app de Naruto.", digest.summary)
    assertEquals("Dark and orange.", digest.look)
    assertEquals(listOf("Pantalla de inicio: tu episodio actual", "Episodios: por arcos"), digest.points)
    assertTrue(digest.more)
  }

  @Test
  fun aShortPlainPlanHasNothingMore() {
    val digest = planDigest("Sigue los episodios.\nGuarda los vistos.", 5)
    assertEquals("Sigue los episodios.", digest.summary)
    assertEquals(listOf("Guarda los vistos"), digest.points)
    assertFalse(digest.more)
  }
}
