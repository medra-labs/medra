package dev.medra.app.ui.agents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.Agent
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.Outcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AgentsState(
  /** Null until the first answer, and again when the assistant cannot be reached. */
  val agents: List<Agent>? = null,
  val loading: Boolean = true,
  /** The agent whose row is open, and the one asked whether to let go. */
  val open: String? = null,
  val letting: String? = null,
  /** The last change did not work. */
  val failed: Boolean = false,
) {
  val yours get() = agents.orEmpty().filter { it.hired }
  val offers get() = agents.orEmpty().filter { !it.hired }
}

class AgentsViewModel(private val client: AgentsClient = AgentsClient()) : ViewModel() {
  private val _state = MutableStateFlow(AgentsState())
  val state: StateFlow<AgentsState> = _state

  init { load() }

  fun load() {
    viewModelScope.launch {
      _state.update { it.copy(loading = true) }
      val agents = client.list()
      _state.update { it.copy(agents = agents, loading = false, failed = false) }
    }
  }

  /** Opens the row in place, or closes it when it is the open one. Only one is open at a time. */
  fun toggle(id: String) = _state.update { it.copy(open = if (it.open == id) null else id, letting = null, failed = false) }

  fun askToLetGo(id: String?) = _state.update { it.copy(letting = id) }

  fun hire(template: String) = change(null) { client.hire(template) }

  fun pause(id: String) = change(id) { client.pause(id) }

  fun resume(id: String) = change(id) { client.resume(id) }

  fun release(id: String) = change(null) { client.release(id) }

  /** Makes the change and reads the list again, so the screen shows what the assistant says is true. */
  private fun change(open: String?, call: suspend () -> Outcome) {
    viewModelScope.launch {
      val outcome = call()
      val agents = client.list()
      _state.update { it.copy(agents = agents ?: it.agents, letting = null, open = if (outcome == Outcome.Done) open else it.open, failed = outcome != Outcome.Done) }
    }
  }
}
