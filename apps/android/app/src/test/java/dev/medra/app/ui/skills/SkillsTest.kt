package dev.medra.app.ui.skills

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.Agent
import dev.medra.app.data.Skill
import dev.medra.app.data.SkillAnswer
import dev.medra.app.data.SkillsClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Ajustes → Habilidades: what the phone reads and sends, the list with its search, and a skill read, edited and written. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
class SkillsTest {
  @get:Rule val rule = createComposeRule()

  private val shipped = Skill("app-maker", "Hacer apps y widgets.", shipped = true, agents = listOf("general"))

  @Test
  fun skillsAreReadAsTheServerSendsThemAndANameIsKeptAsTheServerTakesIt() {
    val read = SkillsClient.skills("""{"skills": [{"name": "app-maker", "description": "Apps.", "archived": false, "own": true, "shipped": true, "agents": ["general"], "versions": 2}]}""").single()
    assertTrue(read.edited)
    assertEquals(listOf("general"), read.agents)
    assertEquals("entrevistas-de-trabajo", SkillsClient.nameOf("  Entrevistas de trabajo! "))
    assertEquals("cafe-y-tes", SkillsClient.nameOf("Café y tés"))
    assertEquals("Job interviews", SkillsClient.title("job-interviews"))
    assertEquals("""{"name":"x","description":"d","body":"b"}""", SkillsClient.writeBody("x", "d", "b", emptyList()))
  }

  @Test
  fun aLongListHasASearchByNameAndWhatItDoes() {
    val skills = (1..7).map { Skill("skill-$it", "Hace la cosa $it.") } + Skill("entrevistas", "Preparar entrevistas de trabajo.")
    val state = SkillsState(skills = skills, loading = false, agents = mapOf("general" to Agent("general", "Medra", "bot", "")))
    rule.setContent { MaterialTheme { SkillsList(state, onBack = {}, onOpen = {}, onNew = {}) } }
    rule.onNodeWithText("Habilidades").assertIsDisplayed()
    rule.onNodeWithTag("skills-search").performTextInput("trabajo")
    rule.onNodeWithText("Entrevistas").assertIsDisplayed()
    rule.onNodeWithText("Skill 1").assertDoesNotExist()
  }

  @Test
  fun aRowSaysWhoseItIsAndWhoHasIt() {
    val state = SkillsState(skills = listOf(shipped), loading = false, agents = mapOf("general" to Agent("general", "Medra", "bot", "")))
    rule.setContent { MaterialTheme { SkillsList(state, onBack = {}, onOpen = {}, onNew = {}) } }
    rule.onNodeWithText("Viene con Medra · La tiene: Medra").assertIsDisplayed()
    rule.onNodeWithTag("skills-search").assertDoesNotExist() // a short list has none
  }

  @Test
  fun aShippedSkillSaysSavingKeepsACopyAndSavesOnlyAChange() {
    var saved: Triple<String, String, String>? = null
    rule.setContent {
      MaterialTheme {
        SkillPage(SkillPageState(skill = shipped.copy(body = "# Apps")), isNew = false, onBack = {}, onSave = { n, d, b -> saved = Triple(n, d, b); true }, onDelete = { true })
      }
    }
    rule.onNodeWithText("App maker").assertIsDisplayed()
    rule.onNodeWithText("Al guardarla se queda tu propia copia. La que viene con Medra no cambia.").assertIsDisplayed()
    rule.onNodeWithTag("skill-save").assertIsNotEnabled() // nothing changed yet
    rule.onNodeWithTag("skill-body").performTextInput("Una línea más. ")
    rule.onNodeWithTag("skill-save").performClick()
    rule.waitForIdle()
    assertEquals("Hacer apps y widgets.", saved?.second)
    assertTrue(saved!!.third.contains("Una línea más."))
  }

  @Test
  fun aNewSkillSaysTheNameItIsKeptBy() {
    rule.setContent { MaterialTheme { SkillPage(SkillPageState(), isNew = true, onBack = {}, onSave = { _, _, _ -> true }, onDelete = { true }) } }
    rule.onNodeWithText("Nueva habilidad").assertIsDisplayed()
    rule.onNodeWithTag("skill-name").performTextInput("Entrevistas de trabajo")
    rule.onNodeWithText("Se guarda como entrevistas-de-trabajo").assertIsDisplayed()
    rule.onNodeWithTag("skill-delete").assertDoesNotExist()
  }

  @Test
  fun thePageWritesThroughTheServerAndSaysWhatToCorrect() = runBlocking {
    val written = mutableListOf<String>()
    val api = object : SkillsApi {
      override suspend fun list() = emptyList<Skill>()

      override suspend fun get(name: String) = null

      override suspend fun write(name: String, description: String, body: String): SkillAnswer {
        written += name
        return SkillAnswer.Kept(Skill(name, description, own = true, body = body))
      }

      override suspend fun archive(name: String) = true

      override suspend fun agents() = emptyList<Agent>()
    }
    val page = SkillPageViewModel(null, api)
    assertFalse(page.save("", "d", "b"))
    assertEquals(SkillProblem.NoName, page.state.value.problem)
    assertFalse(page.save("Algo", " ", "b"))
    assertEquals(SkillProblem.Empty, page.state.value.problem)
    assertTrue(page.save("Entrevistas", "Preparar.", "Preguntas."))
    assertEquals(listOf("entrevistas"), written)
    assertEquals("entrevistas", page.state.value.skill?.name)
  }
}
