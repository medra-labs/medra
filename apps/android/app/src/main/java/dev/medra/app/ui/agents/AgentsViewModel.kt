package dev.medra.app.ui.agents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.Agent
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.Outcome
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AgentsState(
  /** Null until the first answer, and again when the assistant cannot be reached. */
  val agents: List<Agent>? = null,
  val loading: Boolean = true,
  /** The agent whose row is open. */
  val open: String? = null,
  /** The last change did not work. */
  val failed: Boolean = false,
  /** Offers the person put away with "Not now". They come back the next time the screen is opened. */
  val dismissed: Set<String> = emptySet(),
) {
  val yours get() = agents.orEmpty().filter { it.hired }
  val offers get() = offersOf(agents, dismissed)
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

  /** Puts an offer away for now. Nothing changes on the assistant. */
  fun dismiss(id: String) = _state.update { it.copy(dismissed = it.dismissed + id) }

  /** Reads the list again without the first-load state, so a ring goes out when its agent is done. */
  fun refresh() {
    viewModelScope.launch {
      val agents = client.list() ?: return@launch
      _state.update { it.copy(agents = agents) }
    }
  }

  /** Changes the term (days from today, null for no end) or the autonomy of a hire where it is, and keeps its card open. */
  fun terms(id: String, autonomy: String? = null, days: Int? = null, changeTerm: Boolean = false): Deferred<Boolean> = change(id) { client.terms(id, autonomy, days, changeTerm) }

  /** Opens the row in place, or closes it when it is the open one. Only one is open at a time. */
  fun toggle(id: String) = _state.update { it.copy(open = if (it.open == id) null else id, failed = false) }

  /**
   * The changes below say whether they worked, for a button that shows how it went. They run on the model's own scope, so
   * leaving the screen does not cut a change off half way.
   */
  fun hire(template: String): Deferred<Boolean> = change(null) { client.hire(template) }

  fun pause(id: String): Deferred<Boolean> = change(id) { client.pause(id) }

  fun resume(id: String): Deferred<Boolean> = change(id) { client.resume(id) }

  fun release(id: String): Deferred<Boolean> = change(null) { client.release(id) }

  /** Makes the change and reads the list again, so the screen shows what the assistant says is true. */
  private fun change(open: String?, call: suspend () -> Outcome): Deferred<Boolean> =
    viewModelScope.async {
      val outcome = call()
      val agents = client.list()
      _state.update { it.copy(agents = agents ?: it.agents, open = if (outcome == Outcome.Done) open else it.open, failed = outcome != Outcome.Done) }
      outcome == Outcome.Done
    }
}
