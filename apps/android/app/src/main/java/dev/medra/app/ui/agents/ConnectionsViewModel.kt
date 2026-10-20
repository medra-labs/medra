package dev.medra.app.ui.agents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.Agent
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.Connector
import dev.medra.app.data.ConnectorsClient
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the connections screen reads and changes, so it can be tested without a server. */
interface ConnectorsApi {
  suspend fun list(): List<Connector>?

  suspend fun change(name: String, enabled: Boolean? = null, agents: List<String>? = null): Connector?

  suspend fun reconnect(name: String): Connector?

  suspend fun agents(): List<Agent>?

  companion object {
    fun of(client: ConnectorsClient = ConnectorsClient(), agents: AgentsClient = AgentsClient()): ConnectorsApi =
      object : ConnectorsApi {
        override suspend fun list() = client.list()
        override suspend fun change(name: String, enabled: Boolean?, agents: List<String>?) = client.change(name, enabled, agents)
        override suspend fun reconnect(name: String) = client.reconnect(name)
        override suspend fun agents() = agents.list()
      }
  }
}

data class ConnectionsState(
  /** Null until the server answered, and when it could not be reached. */
  val connectors: List<Connector>? = null,
  /** The person's agents, the ones a connector can be given to. */
  val agents: List<Agent> = emptyList(),
  val loading: Boolean = true,
  /** The connector whose card is open. */
  val open: String? = null,
  /** The last change did not reach the server, or it did not take it. */
  val failed: Boolean = false,
)

/**
 * The person's connectors: on or off, and which of their agents may use each. Every change shows what the server answered,
 * never what was asked for, so the screen says what the server holds. With [agentId] the connectors given to that agent
 * come first, as the screen opened from its card.
 */
class ConnectionsViewModel(private val agentId: String? = null, private val api: ConnectorsApi = ConnectorsApi.of()) : ViewModel() {
  private val _state = MutableStateFlow(ConnectionsState())
  val state: StateFlow<ConnectionsState> = _state

  init {
    viewModelScope.launch { api.agents()?.let { all -> _state.update { it.copy(agents = all.filter { a -> a.hired }) } } }
    load()
  }

  fun load() {
    viewModelScope.launch {
      val connectors = api.list()
      _state.update { it.copy(connectors = connectors?.let(::ordered) ?: it.connectors, loading = false) }
    }
  }

  /** Whether one is starting: the screen reads them again until it has settled. */
  val settling: Boolean get() = _state.value.connectors.orEmpty().any { it.connecting }

  fun toggle(name: String) = _state.update { it.copy(open = if (it.open == name) null else name) }

  fun setEnabled(name: String, on: Boolean): Deferred<Boolean> = changed { api.change(name, enabled = on) }

  /** Gives the connector to [agent], or takes it back. */
  fun setAgent(name: String, agent: String, on: Boolean): Deferred<Boolean> {
    val now = _state.value.connectors?.firstOrNull { it.name == name }?.agents.orEmpty()
    val next = if (on) (now + agent).distinct() else now - agent
    return changed { api.change(name, agents = next) }
  }

  fun reconnect(name: String): Deferred<Boolean> = changed { api.reconnect(name) }

  private fun changed(call: suspend () -> Connector?): Deferred<Boolean> =
    viewModelScope.async {
      val answer = call()
      _state.update { s ->
        if (answer == null) s.copy(failed = true)
        else s.copy(failed = false, connectors = s.connectors?.map { if (it.name == answer.name) answer else it })
      }
      answer != null
    }

  private fun ordered(connectors: List<Connector>): List<Connector> =
    if (agentId == null) connectors else connectors.sortedByDescending { agentId in it.agents }
}
