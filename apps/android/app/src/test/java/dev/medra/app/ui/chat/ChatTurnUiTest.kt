package dev.medra.app.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.contract.Piece
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.AssistantEvent.Ask
import dev.medra.app.data.AssistantEvent.Delta
import dev.medra.app.data.AssistantEvent.Done
import dev.medra.app.data.AssistantEvent.Status
import dev.medra.app.data.MedraApp
import dev.medra.app.data.ReplySplit
import dev.medra.app.ui.apps.LocalOpenApp
import dev.medra.app.ui.components.LocalMedraApps
import dev.medra.app.ui.render.PieceView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A turn of the conversation drawn as it is in the app, fed a whole stream one event at a time: what runs is on screen
 * once, never above and below. And the app cards: one appears for an app made in the turn, and a tap opens that app.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class ChatTurnUiTest {
  @get:Rule val rule = createComposeRule()

  private var turn by mutableStateOf(ChatTurn("hola"))
  private val opened = ArrayList<String>()

  /**
   * The clock moves only when a test says so: a working line shimmers for as long as it works, so the screen is never
   * idle on its own.
   */
  private fun settle() = rule.mainClock.advanceTimeBy(2_000)

  private fun show(apps: List<MedraApp>? = null) {
    rule.mainClock.autoAdvance = false
    rule.setContent {
      CompositionLocalProvider(LocalOpenApp provides { id: String -> opened += id }, LocalMedraApps provides apps) {
        MaterialTheme { TurnView(turn, canRetry = true, onSay = {}, onTap = {}, onAnswer = { allow -> turn = turn.answeredWith(allow) }, onOffer = { _, _ -> }, onRetry = {}) }
      }
    }
    settle()
  }

  /** One event of the stream, as the view model folds it, then the screen settles. */
  private fun send(event: AssistantEvent) {
    rule.runOnUiThread {
      val next = turnAfter(turn, event)
      val parts = ReplySplit.of(next.text)
      turn = next.copy(before = parts.before, after = parts.after)
    }
    settle()
  }

  private fun countOf(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size

  @Test
  fun anAppMadeInOneCallOpensStraightToItsStepsWithoutSayingTheCallTwice() {
    show()
    send(Status("Haciendo una app"))
    send(AssistantEvent.RoleStart("r2", "r1", "builder", "Haciendo una app"))
    send(Status("Leyendo una guía", nested = true, run = "r2"))
    send(Status("Pensando", nested = true, run = "r2"))
    send(Status("Comprobando que funciona", nested = true, run = "r2"))
    send(Done("Hecha."))
    // Folded, one line says the call and how many steps it took (Pensando is not one of them).
    rule.onNodeWithText("Haciendo una app · 2 steps").performClick()
    settle()
    assertEquals(1, countOf("Haciendo una app"))
    assertEquals(1, countOf("Leyendo una guía"))
    assertEquals(0, countOf("Pensando"))
  }

  @Test
  fun theStatusShowsOnceThroughAWholeStream() {
    show()
    assertEquals(1, countOf("Making the answer"))
    send(Status("Reading notes"))
    assertEquals(1, countOf("Reading notes"))
    assertEquals(0, countOf("Making the answer"))
    send(Delta("Tienes "))
    assertEquals(1, countOf("Reading notes"))
    send(Delta("tres notas."))
    assertEquals(1, countOf("Reading notes"))
    send(Done("Tienes tres notas."))
    // Done: the step is in the compartment above the words, once.
    assertEquals(1, countOf("Reading notes"))
    rule.onNodeWithText("Tienes tres notas.").assertExists()
  }

  @Test
  fun severalStatusesShowOnlyTheOneRunning() {
    show()
    send(Status("Reading notes"))
    send(Status("Looking at the weather"))
    assertEquals(0, countOf("Reading notes"))
    assertEquals(1, countOf("Looking at the weather"))
    send(Status("Looking at the weather"))
    assertEquals(1, countOf("Looking at the weather"))
    send(Delta("Llueve."))
    send(Done("Llueve."))
    // Two steps: one line that says so, and nothing running below.
    rule.onAllNodesWithText("Looking at the weather").assertCountEquals(0)
    assertEquals(1, countOf("Took 2 steps"))
  }

  @Test
  fun aStepAllowedThroughAQuestionShowsOnce() {
    show()
    send(Ask("q1", "Reading a note", "name: Diario"))
    assertEquals(1, countOf("Reading a note"))
    rule.onNodeWithText("Allow").performClick()
    settle()
    // The backend's status for the allowed call is the question's title: it was drawn twice, above and below.
    send(Status("Reading a note"))
    assertEquals(1, countOf("Reading a note"))
    send(Delta("Ayer fuiste a correr."))
    assertEquals(1, countOf("Reading a note"))
    send(Done("Ayer fuiste a correr."))
    assertEquals(1, countOf("Reading a note"))
  }

  @Test
  fun anAppMadeInTheTurnIsACardThatOpensIt() {
    show()
    send(Status("Making an app"))
    send(AssistantEvent.App(MedraApp("agua", "Agua", "glass-water", "tracker", "Tracker")))
    send(Done("Ya la tienes."))
    rule.onNodeWithText("Agua").assertExists()
    rule.onNodeWithText("New app · Tracker").assertExists()
    rule.onNodeWithContentDescription("Open Agua").performClick()
    assertEquals(listOf("agua"), opened)
  }

  @Test
  fun whatTheAgentDidIsACardUnderTheAnswer() {
    show()
    send(AssistantEvent.Card(dev.medra.app.data.ChatCard.Note("Compra", "Leche", made = true)))
    send(AssistantEvent.Card(dev.medra.app.data.ChatCard.ReminderSet(dev.medra.app.data.StoredApp("agua", "Agua", "glass-water", "Hidratación"), on = true, times = listOf("09:00", "11:00", "13:00"), days = listOf(1, 3))))
    send(AssistantEvent.Card(dev.medra.app.data.ChatCard.Search("tiempo en Vigo", listOf(dev.medra.app.data.Source("Vigo hoy", "https://www.example.org/vigo")))))
    send(Done("Hecho."))
    // A note: its name and first line.
    rule.onNodeWithText("Compra").assertExists()
    rule.onNodeWithText("New note · Leche").assertExists()
    // A reminder: when, and a tap opens its app.
    rule.onNodeWithText("Reminder 3 times a day, 09:00 to 13:00 · Mon, Wed").assertExists()
    rule.onNodeWithContentDescription("Open Agua", substring = true).performClick()
    assertEquals(listOf("agua"), opened)
    // A search: where the answer came from, opening in place to its pages.
    rule.onNodeWithText("Searched the web · 1 source").assertExists()
    assertEquals(0, countOf("example.org"))
    rule.onNodeWithText("tiempo en Vigo").performClick()
    settle()
    rule.onNodeWithText("Vigo hoy").assertExists()
    rule.onNodeWithText("example.org").assertExists()
  }

  @Test
  fun aShortcutInAScreenIsTheAppsCardAndOpensIt() {
    val agua = MedraApp("agua", "Agua", "glass-water", "tracker", "Tracker")
    rule.mainClock.autoAdvance = false
    rule.setContent {
      CompositionLocalProvider(LocalOpenApp provides { id: String -> opened += id }, LocalMedraApps provides listOf(agua)) {
        MaterialTheme {
          androidx.compose.foundation.layout.Column {
            PieceView(Piece.Shortcut(app = "agua", text = "Llevas 3 vasos"))
            PieceView(Piece.Shortcut(app = "Pasos"))
          }
        }
      }
    }
    settle()
    rule.onNodeWithText("Llevas 3 vasos").assertExists()
    rule.onNodeWithContentDescription("Open Agua").performClick()
    assertEquals(listOf("agua"), opened)
    // An app the person does not have is a quiet line that opens nothing.
    rule.onNodeWithText("Pasos").performClick()
    assertEquals(listOf("agua"), opened)
    assertTrue(rule.onAllNodesWithText("Open Pasos").fetchSemanticsNodes().isEmpty())
  }
}
