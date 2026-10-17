package dev.medra.app.ui.conversations

import androidx.lifecycle.ViewModel
import dev.medra.app.data.Conversation
import dev.medra.app.data.ConversationsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ConversationsUiState(
  /** The agents that can filter the list. A null filter means all of them. */
  val agents: List<String>,
  val filter: String?,
  val conversations: List<Conversation>,
)

class ConversationsViewModel(
  private val repository: ConversationsRepository,
  private val filterAgents: List<String> = listOf("Medra", "Planner"),
) : ViewModel() {
  private val _uiState = MutableStateFlow(stateFor(null))
  val uiState: StateFlow<ConversationsUiState> = _uiState.asStateFlow()

  fun select(agent: String?) {
    _uiState.value = stateFor(agent)
  }

  private fun stateFor(agent: String?) =
    ConversationsUiState(
      agents = filterAgents,
      filter = agent,
      conversations = repository.conversations.filter { agent == null || it.agent == agent },
    )
}
