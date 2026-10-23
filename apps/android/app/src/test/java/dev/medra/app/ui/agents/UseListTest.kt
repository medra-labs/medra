package dev.medra.app.ui.agents

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.Agent
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.Given
import dev.medra.app.data.UseKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * What an agent can use, over the whole table of kinds (apps, skills, connections): one component and one client for all
 * of them (AGENTS.md). Each kind folds into one line with the level of every other one and how many exceptions there are;
 * open, the level of every other one and each exception are one tap from their levels, an exception can be taken away, and
 * "Añadir" offers the rest. What is sent and read back has the same shape for every kind.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
class UseListTest {
  @get:Rule val rule = createComposeRule()

  /** For each kind: the section's name, its levels in Spanish, and what it is sent and answered with. */
  private data class Row(val title: String, val words: Map<String, String>, val set: String, val unset: String, val others: String, val answer: String)

  private val table = mapOf(
    UseKind.Apps to Row(
      "Acceso a apps", mapOf("none" to "Nada", "read" to "Leer", "change" to "Leer y cambiar"),
      set = """{"app":"uno","level":"read"}""", unset = """{"app":"uno","level":null}""", others = """{"others":"read"}""",
      answer = """"access": {"levels": {"uno": "read"}, "others": "none"}""",
    ),
    UseKind.Skills to Row(
      "Habilidades", mapOf("off" to "No", "on" to "Sí"),
      set = """{"name":"uno","on":true}""", unset = """{"name":"uno","on":null}""", others = """{"others":true}""",
      answer = """"skills": {"levels": {"uno": "on"}, "others": "off"}""",
    ),
    UseKind.Connections to Row(
      "Conexiones", mapOf("off" to "No", "on" to "Sí"),
      set = """{"name":"uno","on":true}""", unset = """{"name":"uno","on":null}""", others = """{"others":true}""",
      answer = """"connections": {"levels": {"uno": "on"}, "others": "off"}""",
    ),
  )

  private val items = listOf(UseItem("uno", "Uno", "droplet"), UseItem("dos", "Dos", "footprints"), UseItem("tres", "Tres"))

  @Test
  fun everyKindIsInTheTable() = assertEquals(UseKind.entries.toSet(), table.keys)

  @Test
  fun everyKindIsSentAndReadInTheSameShape() {
    for ((kind, row) in table) {
      val on = kind.levels[1]
      val read = Given(mapOf("uno" to on), kind.levels[0])
      assertEquals(kind.name, row.set, kind.body("uno", on))
      assertEquals(kind.name, row.unset, kind.body("uno", null))
      assertEquals(kind.name, row.others, kind.body(null, on))
      assertEquals(kind.name, read, kind.answer("""{"id": "a", ${row.answer}}"""))
      // An added exception starts at a level that differs from every other one's.
      for (others in kind.levels) assertNotEquals(kind.name, others, kind.added(others))
      // The list of agents carries every kind, and an agent takes a change of one kind back where it read it.
      val agent = AgentsClient.agents("""[{"id": "a", "name": "A", ${row.answer}}]""").single()
      assertEquals(kind.name, read, agent.given(kind))
      val changed = Given(mapOf("dos" to on), kind.levels[0])
      assertEquals(kind.name, changed, agent.with(kind, changed).given(kind))
    }
    // An older server that sends no skills or connections leaves those sections out.
    assertNull(Agent("a", "A", "bot", "").given(UseKind.Skills))
    assertNull(Agent("a", "A", "bot", "").given(UseKind.Connections))
  }

  @Test
  fun everyKindFoldsIntoOneLineThatSaysTheRestAndHowManyExceptions() {
    var kind by mutableStateOf(UseKind.Apps)
    rule.setContent { MaterialTheme { key(kind) { UseList(kind, Given(mapOf("uno" to kind.levels[1]), kind.levels[0]), items, onSet = { _, _ -> true }) } } }
    for ((each, row) in table) {
      kind = each
      rule.waitForIdle()
      rule.onNodeWithText(row.title).assertIsDisplayed()
      rule.onNodeWithText("${row.words.getValue(each.levels[0])} · 1 excepción").assertIsDisplayed()
      rule.onNodeWithText("Todas las demás").assertDoesNotExist() // folded
      rule.onNodeWithTag("use-${each.path}-summary").performClick()
      rule.onNodeWithText("Todas las demás").assertIsDisplayed()
      rule.onNodeWithText("Uno").assertIsDisplayed()
    }
  }

  @Test
  fun theRestAnExceptionAndAnAddedOneAreEachOneTapFromTheirLevels() {
    var kind by mutableStateOf(UseKind.Apps)
    var given by mutableStateOf(Given(mapOf("uno" to kind.levels[1]), kind.levels[0]))
    val sent = mutableListOf<Pair<String?, String?>>()
    // The server keeps what it is sent and answers with it, which is what the list then shows.
    rule.setContent {
      MaterialTheme {
        key(kind) {
          UseList(kind, given, items, startOpen = true, onSet = { k, level ->
            sent += k to level
            given = when {
              k == null -> given.copy(others = level!!)
              level == null -> given.copy(levels = given.levels - k)
              else -> given.copy(levels = given.levels + (k to level))
            }
            true
          })
        }
      }
    }
    for ((each, row) in table) {
      given = Given(mapOf("uno" to each.levels[1]), each.levels[0])
      kind = each
      rule.waitForIdle()
      // The rest: its level is in sight, a tap opens its levels and one more picks one.
      val last = each.levels.last()
      rule.onNodeWithTag("use-${each.path}-others").performClick()
      rule.onNodeWithTag("use-${each.path}-others-option-$last").assertIsDisplayed().performClick()
      rule.waitForIdle()
      assertEquals(each.name, null to last, sent.last())
      rule.onNodeWithText("Todas las demás").assertIsDisplayed()
      // An exception: "Como las demás" takes it away.
      rule.onNodeWithTag("use-${each.path}-uno").performClick()
      rule.onNodeWithTag("use-${each.path}-uno-follow").assertIsDisplayed().performClick()
      rule.waitForIdle()
      assertEquals(each.name, "uno" to null, sent.last())
      rule.onNodeWithTag("use-${each.path}-uno").assertDoesNotExist()
      // "Añadir" opens the picker with the rest; one picked is an exception that differs from the rest, in sight.
      rule.onNodeWithTag("use-${each.path}-add").performClick()
      rule.onNodeWithTag("use-${each.path}-picker-item-dos").performClick()
      rule.waitForIdle()
      assertEquals(each.name, "dos" to each.added(last), sent.last())
      rule.onNodeWithTag("use-${each.path}-dos").assertIsDisplayed()
      rule.onNodeWithText(row.words.getValue(each.added(last))).assertIsDisplayed()
    }
  }

  @Test
  fun aChangeTheServerDidNotKeepSaysSo() {
    rule.setContent { MaterialTheme { UseList(UseKind.Skills, Given(emptyMap(), "off"), items, startOpen = true, onSet = { _, _ -> false }) } }
    rule.onNodeWithTag("use-skills-others").performClick()
    rule.onNodeWithTag("use-skills-others-option-on").performClick()
    rule.waitForIdle()
    rule.onNodeWithText("No se guardó. Prueba otra vez.").assertIsDisplayed()
    rule.onNodeWithTag("use-skills-others").assert(hasAnyDescendant(hasText("No"))) // the rest stays at what the server has
  }
}
