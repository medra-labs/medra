package dev.medra.app.ui.agents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.Agent
import dev.medra.app.data.AgentTool
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.AppLevel
import dev.medra.app.data.Outcome
import dev.medra.app.data.Connector
import dev.medra.app.data.ConnectorsClient
import dev.medra.app.data.Skill
import dev.medra.app.data.SkillsClient
import dev.medra.app.data.UseKind
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.settings.AppsSettings
import dev.medra.app.ui.apps.AppChanges
import dev.medra.app.ui.apps.AppRow
import dev.medra.app.ui.apps.appRows
import dev.medra.app.ui.apps.rowsAfter
import dev.medra.app.data.Connection
import dev.medra.app.data.NotificationsClient
import kotlinx.coroutines.flow.Flow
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
  /** The apps agents made, with their line of figures. Empty until the backend answers. */
  val apps: List<AppRow> = emptyList(),
  /** Agents let go here whose Undo still waits (ui/actions/Removals.kt): out of the list, back if it is undone. */
  val hidden: Set<String> = emptySet(),
  /** The skills an agent can be given, archived ones left out. Empty until the backend answers. */
  val skills: List<Skill> = emptyList(),
  /** The person's connectors. Empty until the backend answers. */
  val connectors: List<Connector> = emptyList(),
  /** The phone actions of each agent whose card was opened, with Siempre, Preguntar or Nunca; missing until read. */
  val tools: Map<String, List<AgentTool>> = emptyMap(),
) {
  /** Everything of each kind the person has, as an agent's card offers it. */
  val uses: Map<UseKind, List<UseItem>>
    get() = mapOf(
      UseKind.Apps to appItems(apps.map { it.app }),
      UseKind.Skills to skills.map { UseItem(it.name, it.shownTitle, line = it.description) },
      UseKind.Connections to connectors.map { UseItem(it.name, it.title, "plug") },
    )

  val yours get() = agents.orEmpty().filter { it.hired && it.id !in hidden }
  val offers get() = offersOf(agents, dismissed)
}

class AgentsViewModel(
  private val client: AgentsClient = AgentsClient(),
  /** Mutes an agent's notifications: the state the server keeps after it, or null when it was not reached. */
  private val setMuted: suspend (String, Boolean) -> Boolean? = { id, muted -> NotificationsClient().mute(id, muted) },
  private val apps: MedraAppsClient = MedraAppsClient(),
  private val appsSettings: AppsSettings = AppsSettings(),
  private val skillsClient: SkillsClient = SkillsClient(),
  private val connectorsClient: ConnectorsClient = ConnectorsClient(),
  /** Fires when the server can be reached again: the lists are read again then, with no tap. */
  recovered: Flow<Unit> = Connection.shared().recovered,
) : ViewModel() {
  private val _state = MutableStateFlow(AgentsState())
  val state: StateFlow<AgentsState> = _state

  init {
    load()
    viewModelScope.launch { recovered.collect { load() } }
    // An app changed in its page (an entry, paused, deleted): its row follows without reading every app again. One that is
    // new, or not among the rows yet, is read with the rest.
    viewModelScope.launch {
      AppChanges.changes.collect { change ->
        if (!change.deleted && _state.value.apps.none { it.app.id == change.id }) { loadApps(); return@collect }
        val detail = change.app
        _state.update { s -> s.copy(apps = if (change.deleted) s.apps.filter { it.app.id != change.id } else if (detail != null) rowsAfter(s.apps, detail, appsSettings) else s.apps) }
      }
    }
  }

  fun load() {
    viewModelScope.launch {
      _state.update { it.copy(loading = true) }
      val agents = client.list()
      _state.update { it.copy(agents = agents, loading = false, failed = false) }
    }
    loadApps()
    viewModelScope.launch { skillsClient.list()?.let { all -> _state.update { it.copy(skills = all.filter { s -> !s.archived }) } } }
    viewModelScope.launch { connectorsClient.list()?.let { all -> _state.update { it.copy(connectors = all) } } }
  }

  /** The apps and, for each, its page, which holds the figures its line is made of. They are read side by side. */
  fun loadApps() {
    viewModelScope.launch {
      val listed = apps.list() ?: return@launch
      _state.update { it.copy(apps = appRows(listed, emptyMap(), appsSettings)) }
      val details = listed.map { app -> async { apps.get(app.id) } }.awaitAll().filterNotNull().associateBy { it.app.id }
      _state.update { it.copy(apps = appRows(listed, details, appsSettings)) }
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

  /**
   * Sets what the agent can use of [kind]: the level of [key] (null takes it away), or of every other one with a null [key].
   * The card takes what the server read back, so it shows what will be used; nothing changes on the card when it was not
   * kept, and it says so.
   */
  fun setUse(id: String, kind: UseKind, key: String?, level: String?): Deferred<Boolean> =
    viewModelScope.async {
      val kept = client.setUse(id, kind, key, level)
      if (kept != null) _state.update { s -> s.copy(agents = s.agents?.map { if (it.id == id) it.with(kind, kept) else it }) }
      kept != null && when {
        key == null -> kept.others == level
        level == null -> key !in kept.levels
        else -> kept.levels[key] == level
      }
    }

  /** Opens the row in place, or closes it when it is the open one. Only one is open at a time. Opened, its phone actions are read. */
  fun toggle(id: String) {
    _state.update { it.copy(open = if (it.open == id) null else id, failed = false) }
    if (_state.value.open == id) viewModelScope.launch { client.tools(id)?.let { tools -> _state.update { s -> s.copy(tools = s.tools + (id to tools)) } } }
  }

  /**
   * The person's Siempre, Preguntar or Nunca for [tool] of [id] ([permission] null gives it back). True once the server read
   * it back as chosen; what shows is always what it read back.
   */
  fun setTool(id: String, tool: String, permission: String?): Deferred<Boolean> =
    viewModelScope.async {
      val kept = client.setTool(id, tool, permission) ?: return@async false
      _state.update { s -> s.copy(tools = s.tools + (id to kept)) }
      kept.firstOrNull { it.tool == tool }?.let { it.chosen == (permission != null) && (permission == null || it.permission == permission) } == true
    }

  /**
   * The changes below say whether they worked, for a button that shows how it went. They run on the model's own scope, so
   * leaving the screen does not cut a change off half way.
   */
  fun hire(template: String, apps: Map<String, AppLevel> = emptyMap(), others: AppLevel? = null): Deferred<Boolean> = change(null) { client.hire(template, apps = apps, others = others) }

  fun pause(id: String): Deferred<Boolean> = change(id) { client.pause(id) }

  fun resume(id: String): Deferred<Boolean> = change(id) { client.resume(id) }

  fun release(id: String): Deferred<Boolean> = change(null) { client.release(id) }

  /** The agent leaves the list while its Undo waits ([hidden] true), or comes back to it. */
  fun hide(id: String, hidden: Boolean) = _state.update { it.copy(hidden = if (hidden) it.hidden + id else it.hidden - id, open = if (hidden && it.open == id) null else it.open) }

  /**
   * Lets the agent go for good, once its Undo is over. It runs outside the screen's scope, since the person may have left;
   * the list is read again after it when the screen is still there.
   */
  suspend fun releaseForGood(id: String): Boolean {
    val done = client.release(id) == Outcome.Done
    if (done) client.list()?.let { agents -> _state.update { it.copy(agents = agents, hidden = it.hidden - id) } }
    return done
  }

  /** Pauses or resumes the agent now and says whether it worked, for the Undo of a pause, which may run after the screen left. */
  suspend fun setPaused(id: String, paused: Boolean): Boolean {
    val done = (if (paused) client.pause(id) else client.resume(id)) == Outcome.Done
    client.list()?.let { agents -> _state.update { it.copy(agents = agents) } }
    return done
  }

  /** Mutes or unmutes the agent's notifications; the card shows what the server says after it. */
  fun mute(id: String, muted: Boolean): Deferred<Boolean> = change(_state.value.open) { if (setMuted(id, muted) == muted) Outcome.Done else Outcome.Unreachable }

  /** Makes the change and reads the list again, so the screen shows what the assistant says is true. */
  private fun change(open: String?, call: suspend () -> Outcome): Deferred<Boolean> =
    viewModelScope.async {
      val outcome = call()
      val agents = client.list()
      _state.update { it.copy(agents = agents ?: it.agents, open = if (outcome == Outcome.Done) open else it.open, failed = outcome != Outcome.Done) }
      outcome == Outcome.Done
    }
}
