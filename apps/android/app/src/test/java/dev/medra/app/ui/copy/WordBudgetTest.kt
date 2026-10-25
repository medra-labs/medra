package dev.medra.app.ui.copy

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import dev.medra.app.ui.actions.Removals
import dev.medra.app.ui.learning.AboutApi
import dev.medra.app.ui.learning.KnownSections
import dev.medra.app.ui.learning.LearningViewModel
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.AdaptingKind
import dev.medra.app.data.CHANGE_KINDS
import dev.medra.app.ui.settings.AutonomyRows
import dev.medra.app.ui.settings.AutonomyState
import dev.medra.app.ui.settings.SettingsContent
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Every screen within its word budget ([WordBudgets]), drawn with full stand-in data at rest: nothing opened, nothing
 * searched. Each line is also held to [WordBudgets.LINE]. The same checks run in Spanish and in English.
 */
abstract class WordBudgetChecks {
  @get:Rule val rule = createComposeRule()

  /** The words drawn by [content], as the person would read them, line by line. */
  protected fun lines(content: @Composable () -> Unit): List<String> {
    rule.setContent { MaterialTheme { content() } }
    rule.waitForIdle()
    return rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
      .fetchSemanticsNodes()
      .flatMap { node -> node.config[SemanticsProperties.Text].map { it.text } }
      .filter { it.isNotBlank() }
  }

  protected fun within(screen: String, budget: Int, content: @Composable () -> Unit) {
    val shown = lines(content)
    val words = wordCount(shown)
    assertTrue("$screen shows $words words, over its budget of $budget: $shown", words <= budget)
    val long = shown.filter { wordCount(listOf(it)) > WordBudgets.LINE }
    assertTrue("$screen has lines over ${WordBudgets.LINE} words: $long", long.isEmpty())
  }

  @Test
  fun settings_stays_within_its_budget() = within("Ajustes", WordBudgets.SETTINGS) {
    SettingsContent(onBack = {}, onOpen = {}, onSetting = {}, server = null, onSearching = {}, version = {})
  }

  @Test
  fun known_stays_within_its_budget_with_every_section_folded() {
    val model = LearningViewModel(AboutApi())
    within("Lo que sé de ti", WordBudgets.KNOWN) {
      val state by model.state.collectAsState()
      KnownSections(state, model, Removals(), onNote = {}, onNotes = {}, onPreferences = {})
    }
  }

  @Test
  fun autonomy_stays_within_its_budget() = within("Autonomía", WordBudgets.AUTONOMY) {
    AutonomyRows(AutonomyState(kinds = CHANGE_KINDS.map { AdaptingKind(it, "propose") }), {}, { _, _ -> })
  }
}

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
class WordBudgetSpanishTest : WordBudgetChecks()

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "en-w360dp-h740dp-xxhdpi")
class WordBudgetEnglishTest : WordBudgetChecks()
