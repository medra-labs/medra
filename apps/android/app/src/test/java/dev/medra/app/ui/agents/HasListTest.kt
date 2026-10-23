package dev.medra.app.ui.agents

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.Given
import dev.medra.app.data.UseKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * What an agent has of a kind it has or not (skills, MCP servers), over the whole table of kinds (docs/DESIGN.md): folded,
 * a count; open, only what it has, each with edit and remove, and "Añadir" with a search over the rest. Apps go through the
 * same function and keep their levels and "Todas las demás".
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
class HasListTest {
  @get:Rule val rule = createComposeRule()

  /** For each kind it has or not: its name on screen, folded with one. */
  private val table = mapOf(UseKind.Skills to "Skills · 1", UseKind.Connections to "Servidores MCP · 1")

  private val items = listOf(UseItem("uno", "Uno", "droplet"), UseItem("dos", "Dos", "footprints"), UseItem("tres", "Tres"))

  @Test
  fun theTableHasEveryKindWithoutLevels() {
    assertEquals(UseKind.entries.filter { !it.levelled }.toSet(), table.keys)
    assertTrue(UseKind.Apps.levelled)
  }

  @Test
  fun foldedItCountsWhatTheAgentHasAndOpenItShowsOnlyThat() {
    var kind by mutableStateOf(UseKind.Skills)
    rule.setContent { MaterialTheme { key(kind) { AgentUse(kind, Given(mapOf("uno" to "on"), "off"), items, onSet = { _, _ -> true }, onEdit = {}) } } }
    for ((each, folded) in table) {
      kind = each
      rule.waitForIdle()
      rule.onNodeWithText(folded).assertIsDisplayed()
      rule.onNodeWithTag("use-${each.path}-summary").performClick()
      rule.onNodeWithTag("use-${each.path}-uno").assertIsDisplayed()
      rule.onNodeWithText("Dos").assertDoesNotExist()
      rule.onNodeWithText("Todas las demás").assertDoesNotExist()
      rule.onNodeWithText("Sí").assertDoesNotExist()
    }
  }

  @Test
  fun editOpensItRemoveTakesItAwayAndAddOffersTheRest() {
    var kind by mutableStateOf(UseKind.Skills)
    var given by mutableStateOf(Given(mapOf("uno" to "on"), "off"))
    val sent = mutableListOf<Pair<String?, String?>>()
    val edited = mutableListOf<String>()
    rule.setContent {
      MaterialTheme {
        key(kind) {
          AgentUse(kind, given, items, startOpen = true, onEdit = { edited += it }, onSet = { k, level ->
            sent += k to level
            given = if (level == null) given.copy(levels = given.levels - k!!) else given.copy(levels = given.levels + (k!! to level))
            true
          })
        }
      }
    }
    for (each in table.keys) {
      given = Given(mapOf("uno" to "on"), "off")
      kind = each
      rule.waitForIdle()
      rule.onNodeWithTag("use-${each.path}-uno-edit").performClick()
      assertEquals(each.name, "uno", edited.last())
      // "Añadir" opens the search straight away, with no trigger that says "Elige…".
      rule.onNodeWithTag("use-${each.path}-add").performClick()
      rule.onNodeWithTag("use-${each.path}-picker-trigger").assertDoesNotExist()
      rule.onNodeWithText("Elige…").assertDoesNotExist()
      rule.onNodeWithTag("use-${each.path}-picker-item-uno").assertDoesNotExist() // it has it already
      rule.onNodeWithTag("use-${each.path}-picker-item-dos").performClick()
      rule.waitForIdle()
      assertEquals(each.name, "dos" to "on", sent.last())
      rule.onNodeWithTag("use-${each.path}-dos").assertIsDisplayed()
      // Remove takes it back to nothing given, and it leaves the list.
      rule.onNodeWithTag("use-${each.path}-uno-remove").performClick()
      rule.waitForIdle()
      assertEquals(each.name, "uno" to null, sent.last())
      rule.onNodeWithTag("use-${each.path}-uno").assertDoesNotExist()
    }
  }

  @Test
  fun anAgentThatHadEveryOtherOneShowsAllOfThemAndRemovingOneKeepsItOff() {
    val sent = mutableListOf<Pair<String?, String?>>()
    rule.setContent { MaterialTheme { AgentUse(UseKind.Skills, Given(mapOf("tres" to "off"), "on"), items, startOpen = true, onEdit = {}, onSet = { k, l -> sent += k to l; true }) } }
    rule.onNodeWithText("Skills · 2").assertIsDisplayed()
    rule.onNodeWithTag("use-skills-uno").assertIsDisplayed()
    rule.onNodeWithTag("use-skills-tres").assertDoesNotExist()
    rule.onNodeWithTag("use-skills-uno-remove").performClick()
    rule.waitForIdle()
    assertEquals("uno" to "off", sent.last())
  }

  @Test
  fun appsKeepTheirLevelsAndEveryOtherApp() {
    rule.setContent { MaterialTheme { AgentUse(UseKind.Apps, Given(emptyMap(), "read"), items, startOpen = true, onEdit = {}, onSet = { _, _ -> true }) } }
    rule.onNodeWithText("Todas las demás").assertIsDisplayed()
  }

  @Test
  fun hasFollowsTheOneRule() {
    assertTrue(Given(mapOf("a" to "on"), "off").has("a"))
    assertFalse(Given(emptyMap(), "off").has("a"))
    assertTrue(Given(emptyMap(), "on").has("a"))
    assertFalse(Given(mapOf("a" to "off"), "on").has("a"))
  }
}
