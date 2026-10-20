package dev.medra.app.ui.apps

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The app's own agent over the app at 360 dp, in Spanish: its header, a hint before anything is said, the person's bubble
 * and the agent's words, a message sent from its bar; and the panel that says what Medra's agents may do with the data.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
class AppAgentSheetUiTest {
  @get:Rule val rule = createComposeRule()

  /** The avatar breathes and the status line shimmers for as long as they are shown: the clock moves only when told. */
  private fun still() { rule.mainClock.autoAdvance = false }

  @Test
  fun theSheetShowsTheAgentTheThreadAndSendsFromItsBar() {
    var state by mutableStateOf(AppAgentState(open = true))
    val sent = mutableListOf<String>()
    var closed = false
    var renewed = false
    still()
    rule.setContent {
      MaterialTheme {
        AppAgentSheet(state, "correr", "Correr", "footprints", onSend = { sent += it; true }, onNew = { renewed = true }, onClose = { closed = true })
      }
    }
    rule.mainClock.advanceTimeBy(1_000)
    rule.onNodeWithText("Agente de Correr").assertIsDisplayed()
    rule.onNodeWithText("Cuéntale lo que hiciste o pregúntale cómo vas. Solo ve Correr.").assertIsDisplayed()
    rule.onNode(hasSetTextAction()).performTextInput("apunta que hoy corrí 5 km")
    rule.onNode(hasSetTextAction()).performImeAction()
    assertEquals(listOf("apunta que hoy corrí 5 km"), sent)
    rule.runOnIdle { state = AppAgentState(open = true, exchanges = listOf(AppAgentExchange("apunta que hoy corrí 5 km", "Apuntado: 5 km hoy.", done = true))) }
    rule.mainClock.advanceTimeBy(1_000)
    rule.onNodeWithText("apunta que hoy corrí 5 km").assertIsDisplayed()
    rule.onNodeWithText("Apuntado: 5 km hoy.").assertIsDisplayed()
    rule.onNodeWithContentDescription("Conversación nueva").performClick()
    rule.onNodeWithContentDescription("Cerrar").performClick()
    assertEquals(true, renewed)
    assertEquals(true, closed)
  }

  @Test
  fun whileItWorksAStatusLineSaysWhat() {
    still()
    rule.setContent {
      MaterialTheme {
        AppAgentSheet(AppAgentState(open = true, exchanges = listOf(AppAgentExchange("¿cómo voy este mes?", status = "Usando los datos de una app"))), "correr", "Correr", "footprints", { true }, {}, {})
      }
    }
    rule.mainClock.advanceTimeBy(1_000)
    rule.onNodeWithText("Usando los datos de una app").assertIsDisplayed()
  }

  @Test
  fun thePanelMarksTheAnswerAndChangesIt() {
    var access by mutableStateOf("ask")
    var agent by mutableStateOf(true)
    rule.setContent {
      MaterialTheme { AgentAccessPanel(access, agent, onAccess = { access = it }, onAgent = { agent = it }, onClose = {}) }
    }
    rule.onNodeWithText("¿Pueden los agentes de Medra usar los datos de esta app?").assertIsDisplayed()
    rule.onNodeWithText("Preguntarme cada vez").assertIsSelected()
    rule.onNodeWithText("Nunca").assertIsNotSelected().performClick()
    assertEquals("deny", access)
    rule.onNodeWithText("Nunca").assertIsSelected()
    rule.onNodeWithText("Sí").performClick()
    assertEquals("allow", access)
    rule.onNodeWithText("Su propio agente").assertIsDisplayed()
  }

  @Test
  fun aLiveAppHasNoAgentOfItsOwnToTurnOn() {
    rule.setContent { MaterialTheme { AgentAccessPanel("allow", null, {}, {}, {}) } }
    rule.onNodeWithText("Su propio agente").assertDoesNotExist()
  }
}
