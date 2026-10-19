package dev.medra.app.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import dev.medra.app.ui.motion.SoftText
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.Agent
import dev.medra.app.settings.MotionSettings
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.textSwap
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The conversation's header: its title, which changes softly where it is when a better one arrives (at once with less
 * motion), the agent's name under it, and the title as a tray to type a new name into.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class ChatHeaderUiTest {
  @get:Rule val rule = createComposeRule()

  private val face = Agent("general", "Medra", "sparkles", "")
  private var title by mutableStateOf<String?>("¿me ayudas a planear los…")
  private var renaming by mutableStateOf(false)
  private val renamed = ArrayList<String>()

  private fun show(motion: MotionSettings = MotionSettings()) {
    rule.mainClock.autoAdvance = false
    rule.setContent {
      CompositionLocalProvider(LocalMotion provides motion) {
        MaterialTheme {
          ChatHeaderFace(face, emptyList(), onBack = {}, title = title, renaming = renaming, onRename = { renamed += it }, onRenameEnd = { renaming = false })
        }
      }
    }
    rule.mainClock.advanceTimeBy(1_000)
  }

  @Test
  fun theTitleArrivesSoftlyInThePlaceOfTheFirstWords() {
    show()
    rule.onNodeWithText("¿me ayudas a planear los…").assertIsDisplayed()
    rule.onNodeWithText("Medra").assertIsDisplayed()
    rule.runOnUiThread { title = "Plan de entrenamiento semanal" }
    // A moment in, the old words are leaving and the new ones are not in focus yet: both are there, in one place.
    rule.mainClock.advanceTimeBy(80)
    rule.onAllNodesWithText("¿me ayudas a planear los…").assertCountEquals(1)
    rule.mainClock.advanceTimeBy(1_000)
    rule.onAllNodesWithText("¿me ayudas a planear los…").assertCountEquals(0)
    rule.onNodeWithText("Plan de entrenamiento semanal").assertIsDisplayed()
  }

  @Test
  fun withLessMotionTheTitleJustChanges() {
    // The line on its own: the avatar beside it has its own motion settings.
    rule.setContent {
      CompositionLocalProvider(LocalMotion provides MotionSettings().reducedIf(true)) { MaterialTheme { SoftText(title.orEmpty(), MaterialTheme.typography.bodyLarge) } }
    }
    val before = rule.mainClock.currentTime
    rule.runOnIdle { title = "Plan de entrenamiento semanal" }
    rule.waitForIdle()
    // Nothing animates: the next frame already has the new words alone.
    assertEquals(true, rule.mainClock.currentTime - before <= 32)
    rule.onAllNodesWithText("¿me ayudas a planear los…").assertCountEquals(0)
    rule.onNodeWithText("Plan de entrenamiento semanal").assertIsDisplayed()
    assertEquals(0, textSwap(MotionSettings().reducedIf(true)).inMillis)
  }

  @Test
  fun aNewConversationIsCalledSoUntilItsFirstMessage() {
    title = null
    show()
    rule.onNodeWithText("New conversation").assertIsDisplayed()
  }

  @Test
  fun renamingTypesTheNewNameInPlaceAndDoneKeepsIt() {
    title = "Plan de entrenamiento semanal"
    show()
    rule.runOnUiThread { renaming = true }
    rule.mainClock.advanceTimeBy(500)
    val field = rule.onNodeWithContentDescription("Conversation name")
    field.performTextReplacement("Mis entrenos")
    field.performImeAction()
    rule.mainClock.advanceTimeBy(500)
    assertEquals(listOf("Mis entrenos"), renamed)
    assertEquals(false, renaming)
  }
}
