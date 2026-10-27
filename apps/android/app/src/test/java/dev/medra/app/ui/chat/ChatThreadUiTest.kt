package dev.medra.app.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The thread follows an answer as it streams while the person is at the end; scrolled up, it stays and offers a way to
 * the latest; a new message always goes to the end.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class ChatThreadUiTest {
  @get:Rule val rule = createComposeRule()

  private var turns by mutableStateOf(listOf(ChatTurn("primera", text = "a", working = false), ChatTurn("segunda", text = "b", working = false)))
  private val follow = ThreadFollow()

  private fun show() {
    rule.setContent {
      MaterialTheme {
        ChatThread(turns, rememberLazyListState(), Modifier.fillMaxSize().testTag("thread"), follow) { _, turn ->
          // Each line of the answer is tall, so a few of them pass the screen.
          Column {
            Text(turn.said)
            turn.text.split(" ").forEach { Text(it, Modifier.fillMaxWidth().height(160.dp)) }
          }
        }
      }
    }
    rule.waitForIdle()
  }

  private fun stream(vararg words: String) {
    for (word in words) {
      rule.runOnIdle { turns = turns.dropLast(1) + turns.last().let { it.copy(text = it.text + " " + word, working = true) } }
      rule.waitForIdle()
    }
  }

  @Test
  fun atTheEndItFollowsTheAnswerAsItStreams() {
    show()
    stream("uno", "dos", "tres", "cuatro", "cinco", "seis")
    rule.onNodeWithText("seis").assertIsDisplayed()
    assertTrue(follow.on)
  }

  @Test
  fun scrolledUpItStaysAndOffersTheLatest() {
    show()
    stream("uno", "dos", "tres", "cuatro", "cinco")
    rule.onNodeWithTag("thread").performTouchInput { swipeDown() }
    rule.waitForIdle()
    assertTrue(!follow.on)
    stream("seis", "siete")
    rule.onNodeWithText("siete").assertIsNotDisplayed()
    rule.onNodeWithContentDescription("Go to the latest").assertIsDisplayed().performClick()
    rule.waitForIdle()
    rule.onNodeWithText("siete").assertIsDisplayed()
  }

  @Test
  fun atTheEndItKeepsTheLastLineInSightWhenTheTurnGrowsAfterItsLastChange() {
    // Once a turn is done its steps open above the words (an animation, not a change of the turn): the answer moves down.
    var above by mutableStateOf(0.dp)
    rule.setContent {
      MaterialTheme {
        ChatThread(turns, rememberLazyListState(), Modifier.fillMaxSize().testTag("thread"), follow) { i, turn ->
          Column {
            if (i == turns.lastIndex) androidx.compose.foundation.layout.Spacer(Modifier.height(above))
            Text(turn.said)
            turn.text.split(" ").forEach { Text(it, Modifier.fillMaxWidth().height(160.dp)) }
          }
        }
      }
    }
    rule.waitForIdle()
    stream("uno", "dos", "tres", "cuatro", "en")
    rule.runOnIdle { above = 240.dp }
    rule.waitForIdle()
    rule.onNodeWithText("en").assertIsDisplayed()
  }

  @Test
  fun aNewMessageAlwaysGoesToTheEnd() {
    show()
    stream("uno", "dos", "tres", "cuatro", "cinco")
    rule.onNodeWithTag("thread").performTouchInput { swipeDown() }
    rule.waitForIdle()
    rule.runOnIdle { turns = turns.map { it.copy(working = false) } + ChatTurn("tercera") }
    rule.waitForIdle()
    rule.onNodeWithText("tercera").assertIsDisplayed()
    assertTrue(follow.on)
  }
}
