package dev.medra.app.ui.agents

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.AppAccess
import dev.medra.app.data.AppLevel
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.AskReply
import dev.medra.app.data.keptWords
import dev.medra.app.data.MedraApp
import dev.medra.app.ui.chat.Answered
import dev.medra.app.ui.chat.Proposal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * An agent's level in each app (services/src/medra/apps/reach.py): what the phone reads and sends, and the question card's
 * three answers when a yes can be kept for an app. "Acceso a apps" itself is the one component for every kind (UseListTest).
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
class AppAccessTest {
  @get:Rule val rule = createComposeRule()

  private val apps = listOf(MedraApp("agua", "Agua", "droplet", "hydration", "Agua"), MedraApp("correr", "Correr", "footprints", "tracker", "Tracker"))

  @Test
  fun theLevelsAreReadAsTheServerSendsThemAndSentAsItTakesThem() {
    val agents = AgentsClient.agents(
      """[{"id": "general", "name": "Medra", "access": {"levels": {"agua": "read"}, "others": "change"}}, {"id": "study", "name": "Estudio", "hired": false, "access": null}, {"id": "old", "name": "Old", "apps": null}]""",
    )
    assertEquals(AppLevel.Read, agents[0].access!!.level("agua"))
    assertEquals(AppLevel.Change, agents[0].access!!.level("correr")) // an app made later takes the agent's default
    assertNull(agents[1].access)
    assertNull(agents[2].access) // a server from before levels
    assertEquals("""{"app":"agua","level":"change"}""", AgentsClient.levelBody("agua", AppLevel.Change))
    assertEquals("""{"template":"study","apps":{"agua":"read","correr":"none"}}""", AgentsClient.hireBody("study", null, mapOf("agua" to AppLevel.Read, "correr" to AppLevel.None)))
    assertEquals("""{"template":"study"}""", AgentsClient.hireBody("study", null, emptyMap()))
    val kept = AgentsClient.access(Json.parseToJsonElement("""{"levels": {"agua": "change", "x": "all"}, "others": "none"}"""))
    assertEquals(AppAccess(mapOf("agua" to AppLevel.Change), AppLevel.None), kept) // a level it does not know is left out
  }

  @Test
  fun aQuestionThatCanBeKeptForAnAppHasThreeAnswersInWords() {
    val ask = AssistantEvent.Ask("ask_1", "Medra quiere apuntar 250 ml en Agua", "el 2026-10-19", always = "Siempre en Agua")
    var asking by mutableStateOf<AssistantEvent.Ask?>(ask)
    var answered by mutableStateOf<Answered?>(null)
    var kept = false
    rule.setContent {
      MaterialTheme {
        Proposal(asking, answered, working = false, onAnswer = { reply ->
          kept = reply == AskReply.Always
          asking = null
          answered = Answered(ask.title, reply.allow, keptWords(ask, reply))
        })
      }
    }
    rule.onNodeWithText("Medra quiere apuntar 250 ml en Agua").assertIsDisplayed()
    rule.onNodeWithText("el 2026-10-19").assertIsDisplayed() // a plain line of detail, with no name above it
    rule.onNodeWithText("Solo esta vez").assertIsDisplayed()
    rule.onNodeWithText("No").assertIsDisplayed()
    rule.onNodeWithText("Siempre en Agua").assertIsDisplayed().performClick()
    rule.waitForIdle()
    assertTrue(kept)
    rule.onNodeWithText("Siempre en Agua").assertIsDisplayed() // the kept yes stays on the quiet line
  }

  @Test
  fun aQuestionWithNothingToKeepHasItsTwoAnswers() {
    rule.setContent { MaterialTheme { Proposal(AssistantEvent.Ask("ask_2", "Medra quiere buscar «Dune» en internet", ""), null, working = false, onAnswer = {}) } }
    rule.onNodeWithText("Permitir").assertIsDisplayed()
    rule.onNodeWithText("Ahora no").assertIsDisplayed()
    rule.onNodeWithText("Solo esta vez").assertDoesNotExist()
  }

  @Test
  fun aPhoneActionTheFirstTimeOffersSiempreSoloEstaVezAndNunca() {
    val ask = AssistantEvent.Ask("ask_3", "Medra quiere poner una alarma a las 7:00", "", always = "Siempre", never = "Nunca")
    var asking by mutableStateOf<AssistantEvent.Ask?>(ask)
    var answered by mutableStateOf<Answered?>(null)
    val replies = ArrayList<AskReply>()
    rule.setContent {
      MaterialTheme {
        Proposal(asking, answered, working = false, onAnswer = { reply -> replies += reply; asking = null; answered = Answered(ask.title, reply.allow, keptWords(ask, reply)) })
      }
    }
    rule.onNodeWithText("Siempre").assertIsDisplayed()
    rule.onNodeWithText("Solo esta vez").assertIsDisplayed()
    rule.onNodeWithText("No").assertDoesNotExist()
    rule.onNodeWithText("Nunca").assertIsDisplayed().performClick()
    rule.waitForIdle()
    assertEquals(listOf(AskReply.Never), replies)
    rule.onNodeWithText("Nunca").assertIsDisplayed() // the kept no stays on the quiet line
  }

  @Test
  fun theAnswerThatKeepsTheYesIsSentOnlyWithAYes() {
    assertEquals("""{"id":"a","allow":true,"always":true}""", AssistantClient.approveBody("a", AskReply.Always))
    assertEquals("""{"id":"a","allow":false}""", AssistantClient.approveBody("a", AskReply.No))
    fun event(type: String, text: String) = AssistantClient.event("data: " + JsonObject(mapOf("type" to JsonPrimitive(type), "text" to JsonPrimitive(text))))
    assertEquals("Siempre en Agua", (event("ask", """{"id": "a", "title": "t", "detail": "", "always": "Siempre en Agua"}""") as AssistantEvent.Ask).always)
    assertEquals(true, (event("answered", """{"id": "a", "allow": true, "always": true}""") as AssistantEvent.Answered).always)
    assertNull((event("ask", """{"id": "a", "title": "t", "detail": ""}""") as AssistantEvent.Ask).always)
  }
}
