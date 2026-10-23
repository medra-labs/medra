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
import dev.medra.app.settings.PickerSettings
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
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

  /** The catalog's entries that match [query], best first: the server's own, then the MCP registry's. */
  suspend fun catalog(query: String = ""): List<CatalogEntry>? = emptyList()

  suspend fun add(
    catalog: String? = null,
    url: String? = null,
    title: String? = null,
    command: String? = null,
    registry: String? = null,
    values: Map<String, String> = emptyMap(),
    setup: String? = null,
  ): ConnectorAnswer = ConnectorAnswer.Refused(null)

  /** Gives [name] the values that set it up; the answer is the connector as it is after the server tried them. */
  suspend fun setup(name: String, values: Map<String, String?>, setup: String? = null): ConnectorAnswer = ConnectorAnswer.Refused(null)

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
        override suspend fun catalog(query: String) = client.catalog(query)
        override suspend fun add(catalog: String?, url: String?, title: String?, command: String?, registry: String?, values: Map<String, String>, setup: String?) =
          client.add(catalog, url, title, command, registry, values, setup)
        override suspend fun setup(name: String, values: Map<String, String?>, setup: String?) = client.setup(name, values, setup)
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
  /** The services that can be added that match [catalogQuery], from the server's catalog and the MCP registry. */
  val catalog: List<CatalogEntry> = emptyList(),
  val catalogQuery: String = "",
  val catalogLoading: Boolean = false,
  /** Whether the list of services is open to pick from. */
  val pickerOpen: Boolean = false,
  /** Whether the panel to add one is open, and which entry is picked in it ("url" for one by its address). */
  val adding: Boolean = false,
  val addOpen: String? = null,
  /** The entry picked, kept even when a later search no longer lists it. */
  val picked: CatalogEntry? = null,
  /** Why the last add or sign-in was not taken, as the server said it. */
  val addError: String? = null,
  val signInError: Pair<String, String?>? = null,
  /** Why the last setup of a connector was not taken, by connector. */
  val setupError: Pair<String, String?>? = null,
  /** The connector whose sign-in is out in the browser, so the screen reads it again until it connects. */
  val signingIn: String? = null,
)

/**
 * The person's connectors: on or off, which of their agents may use each, each tool's Siempre, Preguntar or Nunca,
 * setting them up, signing in, and adding one from the catalog (searched on the server, which adds the MCP registry) or by
 * its address. Every change shows what the server answered, never what was asked for, so the screen says what the server
 * holds. With [agentId] the connectors given to that agent come first, as the screen opened from its card; with
 * [addEntry] the panel to add opens at that entry (a card in a conversation).
 */
class ConnectionsViewModel(
  private val agentId: String? = null,
  private val api: ConnectorsApi = ConnectorsApi.of(),
  addEntry: String? = null,
  private val pickerSettings: PickerSettings = PickerSettings(),
  openEntry: String? = null,
) : ViewModel() {
  private val _state = MutableStateFlow(ConnectionsState(adding = addEntry != null, addOpen = addEntry, open = openEntry))
  val state: StateFlow<ConnectionsState> = _state
  private var searching: Job? = null

  init {
    viewModelScope.launch { api.agents()?.let { all -> _state.update { it.copy(agents = all.filter { a -> a.hired }) } } }
    viewModelScope.launch { api.catalog()?.let { all -> _state.update { s -> s.copy(catalog = all, picked = s.picked ?: all.firstOrNull { it.id == s.addOpen }) } } }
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

  /** Opens or closes the panel to add one. Closed, its search starts again from the whole catalog the next time. */
  fun setAdding(on: Boolean) {
    _state.update { it.copy(adding = on, addOpen = if (on) it.addOpen else null, picked = if (on) it.picked else null, pickerOpen = false, addError = null) }
    if (!on && _state.value.catalogQuery.isNotEmpty()) search("")
  }

  /** Searches the catalog as the person types, a moment after the last key, and keeps only the newest answer. */
  fun search(query: String) {
    _state.update { it.copy(catalogQuery = query, catalogLoading = true) }
    searching?.cancel()
    searching =
      viewModelScope.launch {
        delay(pickerSettings.searchDelayMillis)
        val found = api.catalog(query)
        _state.update { s -> if (s.catalogQuery != query) s else s.copy(catalog = found ?: s.catalog, catalogLoading = false) }
      }
  }

  fun setPickerOpen(open: Boolean) = _state.update { it.copy(pickerOpen = open) }

  /** Picks an entry of the catalog, or "url" for one by its address: the list folds and its details open below it. */
  fun pick(key: String?) =
    _state.update { s -> s.copy(addOpen = key, picked = s.catalog.firstOrNull { it.id == key } ?: s.picked?.takeIf { it.id == key }, pickerOpen = false, addError = null) }

  fun openAdd(entry: String?) = pick(if (_state.value.addOpen == entry) null else entry)

  /**
   * Adds one from the catalog, the MCP [registry] or by its address, with the [values] that set it up. Added, its card
   * opens at the top of the list as the server holds it, which may still need something, with why.
   */
  fun add(
    catalog: String? = null,
    url: String? = null,
    title: String? = null,
    command: String? = null,
    registry: String? = null,
    values: Map<String, String> = emptyMap(),
    setup: String? = null,
  ): Deferred<Boolean> =
    viewModelScope.async {
      when (val answer = api.add(catalog, url, title, command, registry, values, setup)) {
        is ConnectorAnswer.Done -> {
          _state.update { s ->
            s.copy(
              connectors = listOf(answer.connector) + s.connectors.orEmpty().filter { it.name != answer.connector.name },
              adding = false,
              addOpen = null,
              picked = null,
              addError = null,
              open = answer.connector.name,
              catalog = s.catalog.map { if (it.id == (catalog ?: registry)) it.copy(added = true) else it },
            )
          }
          if (_state.value.catalogQuery.isNotEmpty()) search("")
          true
        }
        is ConnectorAnswer.Refused -> {
          _state.update { it.copy(addError = answer.why ?: "") }
          false
        }
      }
    }

  /** Gives [name] what sets it up; the card shows what the server reached with it (connected, a sign-in, or why not). */
  fun setup(name: String, values: Map<String, String?>, setup: String? = null): Deferred<Boolean> =
    viewModelScope.async {
      when (val answer = api.setup(name, values, setup)) {
        is ConnectorAnswer.Done -> {
          _state.update { s -> s.copy(setupError = null, connectors = s.connectors?.map { if (it.name == name) answer.connector else it }) }
          true
        }
        is ConnectorAnswer.Refused -> {
          _state.update { it.copy(setupError = name to answer.why) }
          false
        }
      }
    }

  fun remove(name: String): Deferred<Boolean> =
    viewModelScope.async {
      val removed = api.remove(name)
      if (removed) {
        val gone = _state.value.connectors?.firstOrNull { it.name == name }
        _state.update { s -> s.copy(connectors = s.connectors?.filter { it.name != name }, open = null, catalog = s.catalog.map { if (it.id == (gone?.catalog ?: gone?.registry)) it.copy(added = false) else it }) }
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
