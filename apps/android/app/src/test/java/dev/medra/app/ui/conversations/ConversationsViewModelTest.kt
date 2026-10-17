package dev.medra.app.ui.conversations

import dev.medra.app.data.SampleConversations
import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationsViewModelTest {
  private val viewModel = ConversationsViewModel(SampleConversations())

  @Test
  fun showsEveryConversationAtFirst() {
    assertEquals(4, viewModel.uiState.value.conversations.size)
  }

  @Test
  fun filtersByAgentAndComesBack() {
    viewModel.select("Planner")
    assertEquals(listOf("Exam week"), viewModel.uiState.value.conversations.map { it.title })
    viewModel.select(null)
    assertEquals(4, viewModel.uiState.value.conversations.size)
  }
}
