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
 * An agent's level in each app (services/src/medra/apps/reach.py): what the phone reads and sends, "Acceso a apps" on an
 * agent's card and when hiring, and the question card's three answers when a yes can be kept for an app.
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
  fun eachAppShowsItsLevelAndAChangeShowsWhatTheServerKept() {
    var access by mutableStateOf(AppAccess(mapOf("agua" to AppLevel.Read), AppLevel.None))
    val sent = mutableListOf<Pair<String, AppLevel>>()
    // The server keeps what it is sent, except that it answers with its own read back of every level.
    rule.setContent { MaterialTheme { AppAccessList(access, apps, onLevel = { app, level -> sent += app to level; access = AppAccess(access.levels + (app to level), access.others); true }) } }
    rule.onNodeWithText("Acceso a apps").assertIsDisplayed()
    rule.onNodeWithText("Leer").assertIsDisplayed() // Agua
    rule.onNodeWithText("Nada").assertIsDisplayed() // Correr, which it does not see
    rule.onNodeWithText("Agua").performClick()
    rule.onNodeWithText("Leer y cambiar").assertIsDisplayed().performClick()
    rule.waitForIdle()
    assertEquals(listOf("agua" to AppLevel.Change), sent)
    rule.onNodeWithText("Leer y cambiar").assertIsDisplayed() // the row now says the level the server kept, and folded
    rule.onAllNodesWithText("Leer").fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
  }

  @Test
  fun aLevelTheServerDidNotKeepSaysSoAndTheRowKeepsItsLevel() {
    rule.setContent { MaterialTheme { AppAccessList(AppAccess(others = AppLevel.Read), apps.take(1), onLevel = { _, _ -> false }) } }
    rule.onNodeWithText("Agua").performClick()
    rule.onNodeWithText("Nada").performClick()
    rule.waitForIdle()
    rule.onNodeWithText("No se guardó. Prueba otra vez.").assertIsDisplayed()
    rule.onAllNodesWithText("Leer")[1].assertIsSelected() // the pill stays on what the server has (the first is the row)
  }

  @Test
  fun whenHiringTheAppsStartWithNoneAndOpenInPlace() {
    var given by mutableStateOf(emptyMap<String, AppLevel>())
    rule.setContent { MaterialTheme { HireAccess(given, apps, onChange = { given = it }) } }
    rule.onNodeWithText("Ninguna aún").assertIsDisplayed().performClick()
    rule.onNodeWithText("Correr").performClick()
    rule.onNodeWithText("Leer").performClick()
    rule.waitForIdle()
    assertEquals(mapOf("correr" to AppLevel.Read), given)
    rule.onNodeWithText("1 app").assertIsDisplayed()
  }

  @Test
  fun aQuestionThatCanBeKeptForAnAppHasThreeAnswersInWords() {
    val ask = AssistantEvent.Ask("ask_1", "Medra quiere apuntar 250 ml en Agua", "el 2026-10-19", always = "Siempre en Agua")
    var asking by mutableStateOf<AssistantEvent.Ask?>(ask)
    var answered by mutableStateOf<Answered?>(null)
    var kept = false
    rule.setContent {
      MaterialTheme {
        Proposal(asking, answered, working = false, onAnswer = { allow -> asking = null; answered = Answered(ask.title, allow) }, onAlways = { kept = true; asking = null; answered = Answered(ask.title, true, ask.always) })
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
  fun theAnswerThatKeepsTheYesIsSentOnlyWithAYes() {
    assertEquals("""{"id":"a","allow":true,"always":true}""", AssistantClient.approveBody("a", allow = true, always = true))
    assertEquals("""{"id":"a","allow":false}""", AssistantClient.approveBody("a", allow = false, always = true))
    fun event(type: String, text: String) = AssistantClient.event("data: " + JsonObject(mapOf("type" to JsonPrimitive(type), "text" to JsonPrimitive(text))))
    assertEquals("Siempre en Agua", (event("ask", """{"id": "a", "title": "t", "detail": "", "always": "Siempre en Agua"}""") as AssistantEvent.Ask).always)
    assertEquals(true, (event("answered", """{"id": "a", "allow": true, "always": true}""") as AssistantEvent.Answered).always)
    assertNull((event("ask", """{"id": "a", "title": "t", "detail": ""}""") as AssistantEvent.Ask).always)
  }
}
