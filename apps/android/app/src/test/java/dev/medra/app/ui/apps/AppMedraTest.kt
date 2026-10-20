package dev.medra.app.ui.apps

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.Conversation
import dev.medra.app.data.ConversationStore
import dev.medra.app.data.MedraApp
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.ui.agents.AppsChoice
import dev.medra.app.ui.agents.appsAfter
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Medra inside an app instead of an agent of the app's own, and which apps each agent reaches: what the phone reads from
 * the server, what it keeps of a conversation opened from an app, and the two answers and the apps choice on screen.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
class AppMedraTest {
  @get:Rule val rule = createComposeRule()

  private val row = """{"id": "correr", "name": "Correr", "icon": "footprints", "template": "tracker", "template_name": "Tracker", "note": "", "store": "correr-1a2b3c", "created": "2026-10-19", "program": "root = Reply([])", "data": {"entries": [], "summary": {}}"""

  @Test
  fun theAppSaysHowAgentsChangeItAndItsLatestConversationWithMedra() {
    val now = MedraAppsClient.detail("$row, \"data_changes\": \"allow\", \"conversation\": \"c9\"}")
    assertEquals("allow", now.dataChanges)
    assertEquals("c9", now.conversation)
    val older = MedraAppsClient.detail("$row, \"agent_access\": \"deny\", \"agent\": {\"on\": true, \"conversation\": \"c1\"}}")
    assertEquals("ask", older.dataChanges) // a server from before: agents ask before changing
    assertNull(older.conversation)
  }

  @Test
  fun anAppKeepsItsIdentityWhenItsNoteMovesIntoAStore() {
    fun app(text: String) = MedraAppsClient.app(Json.parseToJsonElement(text) as JsonObject)
    val before = app("""{"id": "agua", "template": "hydration", "note": "App - Agua 3", "created": "2026-10-19"}""")
    val after = app("""{"id": "agua", "template": "hydration", "note": "App - Agua 3", "store": "agua-9f8e7d", "created": "2026-10-19"}""")
    assertEquals(before.incarnation, after.incarnation)
    val fresh1 = app("""{"id": "agua", "template": "hydration", "store": "agua-111111", "created": "2026-10-20"}""")
    val fresh2 = fresh1.copy(store = "agua-222222")
    assertTrue(fresh1.incarnation != fresh2.incarnation) // made again the same day under the same id: another app
  }

  @Test
  fun aConversationKeepsTheAppItWasOpenedFromAndAnOlderOneHasNone() {
    val dir = Files.createTempDirectory("conversations").toFile()
    val store = ConversationStore(dir)
    store.save(Conversation("c1", "Agua", 1L, "Medra", "sparkles", emptyList(), app = "agua", appName = "Agua"))
    assertEquals("agua" to "Agua", store.load("c1")!!.let { it.app to it.appName })
    dir.resolve("c2.json").writeText("""{"id": "c2", "title": "Hola", "updated": 2, "agent": "Medra", "icon": "sparkles", "turns": []}""")
    assertEquals("", store.load("c2")!!.app)
  }

  @Test
  fun anAgentReachesAllAppsOrTheOnesChosenAsTheServerSays() {
    val agents = AgentsClient.agents("""[{"id": "general", "name": "Medra", "apps": null}, {"id": "study", "name": "Estudio", "apps": ["agua"]}, {"id": "planner", "name": "Plan"}]""")
    assertEquals(listOf(null, listOf("agua"), null), agents.map { it.apps })
    assertEquals("""{"apps":null}""", AgentsClient.appsBody(null))
    assertEquals("""{"apps":["agua","correr"]}""", AgentsClient.appsBody(listOf("agua", "correr")))
    assertEquals(listOf("correr"), appsAfter(listOf("agua", "correr"), "agua", picked = true))
    assertEquals(listOf("agua", "correr"), appsAfter(listOf("agua"), "correr", picked = false))
  }

  @Test
  fun thePanelHasTwoAnswersAndSaysWhereReachIsChosen() {
    var access by mutableStateOf("ask")
    rule.setContent { MaterialTheme { AgentAccessPanel(access, onAccess = { access = it }, onClose = {}) } }
    rule.onNodeWithText("Cuando un agente cambia los datos de esta app").assertIsDisplayed()
    rule.onNodeWithText("Preguntarme antes").assertIsSelected()
    rule.onNodeWithText("Adelante").assertIsNotSelected().performClick()
    assertEquals("allow", access)
    rule.onNodeWithText("Adelante").assertIsSelected()
    rule.onNodeWithText("Nunca").assertDoesNotExist()
    rule.onNodeWithText("Qué agentes llegan a esta app se elige en la ficha de cada agente, en Apps.").assertIsDisplayed()
  }

  @Test
  fun theAppsChoiceShowsWhatTheServerKeepsAndSendsTheChange() {
    val apps = listOf(MedraApp("agua", "Agua", "droplet", "hydration", "Agua"), MedraApp("correr", "Correr", "footprints", "tracker", "Tracker"))
    var reach by mutableStateOf<List<String>?>(null)
    val sent = mutableListOf<List<String>?>()
    rule.setContent { MaterialTheme { AppsChoice(reach, apps, onApps = { sent += it; reach = it }) } }
    rule.onNodeWithText("Todas").assertIsDisplayed()
    rule.onNodeWithText("Agua").assertDoesNotExist() // with all of them, there is nothing to pick
    rule.onNodeWithText("Solo estas").performClick()
    assertEquals(listOf("agua", "correr"), sent.last()) // nothing changes until one is taken out
    rule.onNodeWithText("Agua").performClick()
    assertEquals(listOf("correr"), sent.last())
    rule.onNodeWithText("Todas").performClick()
    assertNull(sent.last())
  }
}
