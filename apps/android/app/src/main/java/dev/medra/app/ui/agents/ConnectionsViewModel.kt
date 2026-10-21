package dev.medra.app.ui.agents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.Agent
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.CatalogEntry
import dev.medra.app.data.Connector
import dev.medra.app.data.ConnectorAnswer
import dev.medra.app.data.ConnectorsClient
import dev.medra.app.data.SignInAnswer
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

  suspend fun catalog(): List<CatalogEntry>? = emptyList()

  suspend fun add(catalog: String? = null, url: String? = null, title: String? = null, command: String? = null): ConnectorAnswer = ConnectorAnswer.Refused(null)

  suspend fun remove(name: String): Boolean = false

  suspend fun choose(name: String, tool: String, choice: String?): Connector? = null

  suspend fun signIn(name: String): SignInAnswer = SignInAnswer.Refused(null)

  suspend fun signOut(name: String): Connector? = null

  companion object {
    fun of(client: ConnectorsClient = ConnectorsClient(), agents: AgentsClient = AgentsClient()): ConnectorsApi =
      object : ConnectorsApi {
        override suspend fun list() = client.list()
        override suspend fun change(name: String, enabled: Boolean?, agents: List<String>?) = client.change(name, enabled, agents)
        override suspend fun reconnect(name: String) = client.reconnect(name)
        override suspend fun agents() = agents.list()
        override suspend fun catalog() = client.catalog()
        override suspend fun add(catalog: String?, url: String?, title: String?, command: String?) = client.add(catalog, url, title, command)
        override suspend fun remove(name: String) = client.remove(name)
        override suspend fun choose(name: String, tool: String, choice: String?) = client.choose(name, tool, choice)
        override suspend fun signIn(name: String) = client.signIn(name)
        override suspend fun signOut(name: String) = client.signOut(name)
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
  /** The services that can be added, from the server's catalog. */
  val catalog: List<CatalogEntry> = emptyList(),
  /** Whether the panel to add one is open, and which of its entries is open in it ("url" for one by its address). */
  val adding: Boolean = false,
  val addOpen: String? = null,
  /** Why the last add or sign-in was not taken, as the server said it. */
  val addError: String? = null,
  val signInError: Pair<String, String?>? = null,
  /** The connector whose sign-in is out in the browser, so the screen reads it again until it connects. */
  val signingIn: String? = null,
)

/**
 * The person's connectors: on or off, which of their agents may use each, each tool's Siempre, Preguntar or Nunca,
 * signing in, and adding one from the catalog or by its address. Every change shows what the server answered, never what
 * was asked for, so the screen says what the server holds. With [agentId] the connectors given to that agent come first,
 * as the screen opened from its card; with [addEntry] the panel to add opens at that entry (a card in a conversation).
 */
class ConnectionsViewModel(private val agentId: String? = null, private val api: ConnectorsApi = ConnectorsApi.of(), addEntry: String? = null) : ViewModel() {
  private val _state = MutableStateFlow(ConnectionsState(adding = addEntry != null, addOpen = addEntry))
  val state: StateFlow<ConnectionsState> = _state

  init {
    viewModelScope.launch { api.agents()?.let { all -> _state.update { it.copy(agents = all.filter { a -> a.hired }) } } }
    viewModelScope.launch { api.catalog()?.let { all -> _state.update { it.copy(catalog = all) } } }
    load()
  }

  fun load() {
    viewModelScope.launch {
      val connectors = api.list()
      _state.update { s ->
        val signing = s.signingIn?.takeIf { name -> connectors?.firstOrNull { it.name == name }?.let { !it.connected && !it.failed } ?: true }
        s.copy(connectors = connectors?.let(::ordered) ?: s.connectors, loading = false, signingIn = signing)
      }
    }
  }

  /** Whether one is starting, or a sign-in is out: the screen reads them again until it has settled. */
  val settling: Boolean get() = _state.value.connectors.orEmpty().any { it.connecting } || _state.value.signingIn != null

  fun toggle(name: String) = _state.update { it.copy(open = if (it.open == name) null else name) }

  fun setEnabled(name: String, on: Boolean): Deferred<Boolean> = changed { api.change(name, enabled = on) }

  /** Gives the connector to [agent], or takes it back. */
  fun setAgent(name: String, agent: String, on: Boolean): Deferred<Boolean> {
    val now = _state.value.connectors?.firstOrNull { it.name == name }?.agents.orEmpty()
    val next = if (on) (now + agent).distinct() else now - agent
    return changed { api.change(name, agents = next) }
  }

  fun reconnect(name: String): Deferred<Boolean> = changed { api.reconnect(name) }

  /** Sets [tool] to `allow`, `ask` or `deny` for every agent; the row shows what the server kept. */
  fun choose(name: String, tool: String, choice: String): Deferred<Boolean> = changed { api.choose(name, tool, choice) }

  fun signOut(name: String): Deferred<Boolean> = changed { api.signOut(name) }

  /**
   * Asks the server for the address to sign in at. The screen opens it in the browser; until the connector connects the
   * screen reads it again, also when the person comes back to Medra.
   */
  suspend fun signIn(name: String): SignInAnswer {
    val answer = api.signIn(name)
    _state.update { s ->
      when (answer) {
        is SignInAnswer.Open -> s.copy(signingIn = name, signInError = null)
        is SignInAnswer.Connected -> s.copy(signingIn = null, signInError = null, connectors = answer.connector?.let { c -> s.connectors?.map { if (it.name == c.name) c else it } } ?: s.connectors)
        is SignInAnswer.Refused -> s.copy(signingIn = null, signInError = name to answer.why)
      }
    }
    if (answer is SignInAnswer.Connected) load()
    return answer
  }

  fun setAdding(on: Boolean) = _state.update { it.copy(adding = on, addOpen = if (on) it.addOpen else null, addError = null) }

  fun openAdd(entry: String?) = _state.update { it.copy(addOpen = if (it.addOpen == entry) null else entry, addError = null) }

  /** Adds one from the catalog or by its address. Added, its card opens at the top of the list as the server holds it. */
  fun add(catalog: String? = null, url: String? = null, title: String? = null, command: String? = null): Deferred<Boolean> =
    viewModelScope.async {
      when (val answer = api.add(catalog, url, title, command)) {
        is ConnectorAnswer.Done -> {
          _state.update { s ->
            s.copy(
              connectors = listOf(answer.connector) + s.connectors.orEmpty().filter { it.name != answer.connector.name },
              adding = false,
              addOpen = null,
              addError = null,
              open = answer.connector.name,
              catalog = s.catalog.map { if (it.id == catalog) it.copy(added = true) else it },
            )
          }
          true
        }
        is ConnectorAnswer.Refused -> {
          _state.update { it.copy(addError = answer.why ?: "") }
          false
        }
      }
    }

  fun remove(name: String): Deferred<Boolean> =
    viewModelScope.async {
      val removed = api.remove(name)
      if (removed) {
        val gone = _state.value.connectors?.firstOrNull { it.name == name }
        _state.update { s -> s.copy(connectors = s.connectors?.filter { it.name != name }, open = null, catalog = s.catalog.map { if (it.id == gone?.catalog) it.copy(added = false) else it }) }
      } else {
        _state.update { it.copy(failed = true) }
      }
      removed
    }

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
