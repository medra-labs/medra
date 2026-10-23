package dev.medra.app

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * "Nueva conversación" opens a new, empty conversation every time: two new conversations on the stack are two entries,
 * each with its own view model, and a key keeps its identity when the back stack is saved and read again.
 */
@RunWith(AndroidJUnit4::class)
class ChatKeyTest {
  @get:Rule val rule = createComposeRule()

  private class Thread : ViewModel() {
    val number = ++made
    companion object { var made = 0 }
  }

  @Test
  fun twoNewConversationsAreTwoKeys() {
    assertNotEquals(Chat(), Chat())
    assertNotEquals(Chat().toString(), Chat().toString())
    assertNotEquals(Chat(agent = "planner"), Chat(agent = "planner"))
  }

  @Test
  fun aKeyKeepsItsIdentityWhenSavedAndRead() {
    val key = Chat(agent = "planner")
    val saved = Json.encodeToString(Chat.serializer(), key)
    assertEquals(key, Json.decodeFromString(Chat.serializer(), saved))
  }

  @Test
  fun aSecondNewConversationGetsItsOwnViewModel() {
    Thread.made = 0
    val stack = mutableStateListOf<NavKey>(Home, Chat())
    rule.setContent {
      NavDisplay(
        backStack = stack,
        onBack = { stack.removeAt(stack.lastIndex) },
        entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
        entryProvider = entryProvider {
          entry<Home> { Text("home") }
          entry<Conversations> { Text("conversations") }
          entry<Chat> { val thread: Thread = viewModel { Thread() }; Text("thread ${thread.number}") }
        },
      )
    }
    rule.onNodeWithText("thread 1").assertExists()
    // From the conversations list, "Nueva conversación": the first new one stays below, and this one is empty.
    rule.runOnIdle { stack.add(Conversations) }
    rule.runOnIdle { stack.add(Chat()) }
    rule.waitForIdle()
    rule.onNodeWithText("thread 2").assertExists()
  }
}
