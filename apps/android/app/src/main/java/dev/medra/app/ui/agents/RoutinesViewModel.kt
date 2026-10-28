package dev.medra.app.ui.agents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.Agent
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.AwayBlock
import dev.medra.app.data.AwayEntry
import dev.medra.app.data.CorrectionResult
import dev.medra.app.data.EntitySource
import dev.medra.app.data.HomeEntitiesClient
import dev.medra.app.data.HomeEntity
import dev.medra.app.data.PlanRow
import dev.medra.app.data.PlanValue
import dev.medra.app.data.StepRun
import dev.medra.app.data.TryLast
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import dev.medra.app.data.RouterClient
import dev.medra.app.data.RouterView
import dev.medra.app.data.Routine
import dev.medra.app.data.RoutineResult
import dev.medra.app.data.RoutinesClient
import dev.medra.app.data.Wake
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the routines screen and the log read and change, so they can be tested without a server. */
interface RoutinesApi {
  suspend fun list(agent: String): List<Routine>?

  suspend fun create(agent: String, body: String): RoutineResult

  suspend fun update(agent: String, id: String, body: String): RoutineResult

  suspend fun delete(agent: String, id: String): Boolean

  suspend fun wake(agent: String, id: String): Boolean

  suspend fun log(agent: String?): List<Wake>?

  suspend fun agent(id: String): Agent?

  /** The kinds of schedule the server calls advanced; null when it could not say. */
  suspend fun advanced(): Set<String>? = null

  /** "Not for this agent" ([to] null) or "send it to [to]" on a wake the router caused; null when not taken. */
  suspend fun correct(wake: String, to: String?): CorrectionResult? = null

  /** What corrections taught the router about [agent]; null when it cannot be read. */
  suspend fun router(agent: String): RouterView? = null

  suspend fun forgetExample(agent: String, id: String): RouterView? = null

  suspend fun forgetKeyword(agent: String, word: String): RouterView? = null

  /** The runs of a routine's steps, newest first; null when they cannot be read. */
  suspend fun runs(agent: String, id: String): List<StepRun>? = null

  /** "Probar ahora": runs it for real and answers the run as it stands; null when it could not start. */
  suspend fun tryNow(agent: String, id: String): StepRun? = null

  /** The devices a step can name, to pick by name; null when there is no list (they are typed then). */
  suspend fun entities(): List<HomeEntity>? = null

  /** "Probar con lo último": what would have happened with the last real start; null when it could not be asked. */
  suspend fun tryLast(agent: String, id: String): TryLast? = null

  /** Takes the newer version of the template the routine was made from. */
  suspend fun takeTemplate(agent: String, id: String): RoutineResult = RoutineResult.Unreachable

  companion object {
    fun of(client: RoutinesClient = RoutinesClient(), agents: AgentsClient = AgentsClient(), routing: RouterClient = RouterClient(), home: EntitySource = HomeEntitiesClient()): RoutinesApi =
      object : RoutinesApi {
        override suspend fun runs(agent: String, id: String) = client.runs(agent, id)
        override suspend fun tryNow(agent: String, id: String) = client.tryNow(agent, id)
        override suspend fun tryLast(agent: String, id: String) = client.tryLast(agent, id)
        override suspend fun takeTemplate(agent: String, id: String) = client.takeTemplate(agent, id)
        override suspend fun entities() = home.entities()
        override suspend fun correct(wake: String, to: String?) = routing.correct(wake, to)
        override suspend fun router(agent: String) = routing.view(agent)
        override suspend fun forgetExample(agent: String, id: String) = routing.forgetExample(agent, id)
        override suspend fun forgetKeyword(agent: String, word: String) = routing.forgetKeyword(agent, word)
        override suspend fun list(agent: String) = client.list(agent)
        override suspend fun create(agent: String, body: String) = client.create(agent, body)
        override suspend fun update(agent: String, id: String, body: String) = client.update(agent, id, body)
        override suspend fun delete(agent: String, id: String) = client.delete(agent, id)
        override suspend fun wake(agent: String, id: String) = client.wake(agent, id)
        override suspend fun log(agent: String?) = client.log(agent)
        override suspend fun agent(id: String) = agents.get(id)
        override suspend fun advanced() = client.schedules()?.filter { it.advanced }?.map { it.kind }?.toSet()
      }
  }
}

/** The key of the card a new routine is written in, apart from any routine's id. */
const val NEW_ROUTINE = "new"

data class RoutinesState(
  val agent: Agent? = null,
  /** Null until the server answered, and when it could not be reached. */
  val routines: List<Routine>? = null,
  val loading: Boolean = true,
  /** The card open for editing: a routine's id, [NEW_ROUTINE], or none. */
  val open: String? = null,
  /** What the server said when it refused the last save. */
  val refused: String? = null,
  /** Routines deleted here whose Undo still waits (ui/actions/Removals.kt): out of the list, back if it is undone. */
  val hidden: Set<String> = emptySet(),
  /** The kinds of schedule the server calls advanced, which the editor keeps under Avanzado (`GET /routines/schedules`). */
  val advanced: Set<String> = emptySet(),
  /** What corrections taught the router about this agent (wake/corrections.py); null until read, or when it cannot be. */
  val router: RouterView? = null,
  /** The runs of each routine with steps whose timeline was read, by routine id, newest first. */
  val runs: Map<String, List<StepRun>> = emptyMap(),
  /** The devices a step can name, by name; null when there is no list. */
  val entities: List<HomeEntity>? = null,
)

/** The body that sets a routine's notes; an empty text clears them. */
fun notesBody(notes: String): String = JsonObject(mapOf("notes" to JsonPrimitive(notes.trim()))).toString()

/**
 * [this] with [onChanged] after every change the server kept: made, changed, turned on or paused, deleted, or moved to a
 * newer template. Every change goes through here, so a routine turned on starts listening on the phone at once (charging,
 * places, a phone-only plan) instead of at the phone's next pass.
 */
internal fun RoutinesApi.thenTell(onChanged: () -> Unit): RoutinesApi {
  val inner = this
  return object : RoutinesApi by inner {
    override suspend fun create(agent: String, body: String) = inner.create(agent, body).also { if (it is RoutineResult.Saved) onChanged() }
    override suspend fun update(agent: String, id: String, body: String) = inner.update(agent, id, body).also { if (it is RoutineResult.Saved) onChanged() }
    override suspend fun delete(agent: String, id: String) = inner.delete(agent, id).also { if (it) onChanged() }
    override suspend fun takeTemplate(agent: String, id: String) = inner.takeTemplate(agent, id).also { if (it is RoutineResult.Saved) onChanged() }
  }
}

/** The body that turns on a routine an agent proposed: only the person sends it. */
val ACTIVATE: String = JsonObject(mapOf("proposed" to JsonPrimitive(false), "paused" to JsonPrimitive(false))).toString()

/** One agent's routines: listed, made, changed, paused, woken by hand and deleted, each change read back from the server. */
class RoutinesViewModel(
  private val agentId: String,
  api: RoutinesApi = RoutinesApi.of(),
  /** Fires when the server can be reached again: the routines are read again then, with no tap. */
  recovered: kotlinx.coroutines.flow.Flow<Unit> = kotlinx.coroutines.flow.emptyFlow(),
  /** After every change the server kept: the phone reads again what its routines watch and run on it. */
  onChanged: () -> Unit = {},
) : ViewModel() {
  private val api: RoutinesApi = api.thenTell(onChanged)
  private val _state = MutableStateFlow(RoutinesState())
  val state: StateFlow<RoutinesState> = _state

  init {
    viewModelScope.launch { api.agent(agentId)?.let { a -> _state.update { it.copy(agent = a) } } }
    load()
    viewModelScope.launch { recovered.collect { load() } }
  }

  fun load() {
    viewModelScope.launch {
      // Which kinds are advanced comes with the list, so the editor never shows one as a plain choice first.
      val advanced = async { api.advanced() }
      val router = async { api.router(agentId) }
      val routines = api.list(agentId)
      val kinds = advanced.await()
      val known = router.await()
      _state.update { it.copy(routines = routines ?: it.routines, loading = false, advanced = kinds ?: it.advanced, router = known ?: it.router) }
    }
  }

  /** Deletes an example or a keyword corrections left ([word] for a keyword); the list shows what the server has after. */
  fun forget(example: String? = null, word: String? = null): Deferred<Boolean> =
    viewModelScope.async {
      val after = when {
        example != null -> api.forgetExample(agentId, example)
        word != null -> api.forgetKeyword(agentId, word)
        else -> null
      }
      if (after != null) _state.update { it.copy(router = after) }
      after != null
    }

  /** Opens a card for editing, or closes it when it is the open one. One at a time. */
  fun toggle(key: String) = _state.update { it.copy(open = if (it.open == key) null else key, refused = null) }

  /** Saves the draft as a new routine ([id] null) or over one, and says whether it worked. The card closes when it did. */
  fun save(id: String?, draft: RoutineDraft): Deferred<Boolean> =
    viewModelScope.async {
      if (draft.problems().isNotEmpty()) return@async false
      val result = if (id == null) api.create(agentId, draft.body()) else api.update(agentId, id, draft.body())
      when (result) {
        is RoutineResult.Saved -> {
          _state.update { it.copy(open = null, refused = null) }
          load()
          true
        }
        is RoutineResult.Refused -> { _state.update { it.copy(refused = result.why) }; false }
        RoutineResult.Unreachable -> false
      }
    }

  fun setPaused(id: String, paused: Boolean): Deferred<Boolean> =
    viewModelScope.async {
      val done = api.update(agentId, id, pauseBody(paused)) is RoutineResult.Saved
      load()
      done
    }

  fun delete(id: String): Deferred<Boolean> =
    viewModelScope.async {
      val done = api.delete(agentId, id)
      if (done) _state.update { s -> s.copy(open = null, routines = s.routines?.filter { it.id != id }) }
      load()
      done
    }

  /** The routine leaves the list while its Undo waits, or comes back to it. */
  fun hide(id: String, hidden: Boolean) = _state.update { it.copy(hidden = if (hidden) it.hidden + id else it.hidden - id, open = if (hidden && it.open == id) null else it.open) }

  /** Deletes the routine for good once its Undo is over; it may run after the screen has gone. */
  suspend fun deleteForGood(id: String): Boolean {
    val done = api.delete(agentId, id)
    if (done) _state.update { s -> s.copy(routines = s.routines?.filter { it.id != id }, hidden = s.hidden - id) }
    return done
  }

  /** Reads the runs of a routine's steps, for its timeline. */
  fun loadRuns(id: String) {
    viewModelScope.launch { api.runs(agentId, id)?.let { runs -> _state.update { it.copy(runs = it.runs + (id to runs)) } } }
  }

  /** Reads the devices a step can name, once, for the plan card's picker. */
  fun loadEntities() {
    if (_state.value.entities != null) return
    viewModelScope.launch { api.entities()?.let { found -> _state.update { it.copy(entities = found) } } }
  }

  /**
   * Changes one value of the plan card through the routine's own update, then reads the routines again and says done only
   * when the value the server keeps is the one sent: what the person will see is what was asked.
   */
  fun setValue(id: String, row: PlanRow, value: PlanValue, new: JsonElement): Deferred<Boolean> =
    viewModelScope.async {
      val routine = _state.value.routines?.firstOrNull { it.id == id } ?: return@async false
      val body = valueBody(routine, row, value, new) ?: return@async false
      readBack(id, body) { sameValue(valueAt(it, row.phase, row.index, value.path), new) }
    }

  /** Moves the hour of a routine that wakes at a time, read back the same way. */
  fun setHour(id: String, at: String): Deferred<Boolean> =
    viewModelScope.async {
      val routine = _state.value.routines?.firstOrNull { it.id == id } ?: return@async false
      val body = hourBody(routine, at) ?: return@async false
      readBack(id, body) { it?.schedule?.at == at }
    }

  /** "Activar" on a routine an agent proposed: it is on once the server keeps it neither proposed nor paused. */
  fun activate(id: String): Deferred<Boolean> = viewModelScope.async { readBack(id, ACTIVATE) { it != null && !it.proposed && !it.paused } }

  /** "Ahora no": the proposal goes, as a deletion. */
  fun decline(id: String): Deferred<Boolean> = delete(id)

  private suspend fun readBack(id: String, body: String, kept: (Routine?) -> Boolean): Boolean {
    val result = api.update(agentId, id, body)
    if (result is RoutineResult.Refused) _state.update { it.copy(refused = result.why) }
    if (result !is RoutineResult.Saved) return false
    val fresh = api.list(agentId)
    if (fresh != null) _state.update { it.copy(routines = fresh, refused = null) }
    return kept(fresh?.firstOrNull { it.id == id })
  }

  /** "Probar ahora": runs it for real, then reads its runs and the routines again so the line and the timeline show it. */
  fun tryNow(id: String): Deferred<StepRun?> =
    viewModelScope.async {
      val run = api.tryNow(agentId, id)
      api.runs(agentId, id)?.let { runs -> _state.update { it.copy(runs = it.runs + (id to runs)) } }
      api.list(agentId)?.let { fresh -> _state.update { it.copy(routines = fresh) } }
      run
    }

  /** "Probar con lo último": nothing runs; the card shows what would have happened. */
  fun tryLast(id: String): Deferred<TryLast?> = viewModelScope.async { api.tryLast(agentId, id) }

  /** Changes or clears ("") the notes of a thinking agent's routine; done once the server keeps exactly those. */
  fun setNotes(id: String, notes: String): Deferred<Boolean> =
    viewModelScope.async { readBack(id, notesBody(notes)) { it?.notes?.trim() == notes.trim() } }

  /** Changes how a routine fills its app (when it notifies), read back before it counts as done. */
  fun setFill(id: String, fill: dev.medra.app.data.RoutineFill): Deferred<Boolean> =
    viewModelScope.async { readBack(id, fillBody(fill)) { it?.fill?.notify == fill.notify } }

  /** Takes the newer version of its template, only when the person asks; done once no newer one is offered. */
  fun takeTemplate(id: String): Deferred<Boolean> =
    viewModelScope.async {
      val result = api.takeTemplate(agentId, id)
      if (result is RoutineResult.Refused) _state.update { it.copy(refused = result.why) }
      if (result !is RoutineResult.Saved) return@async false
      val fresh = api.list(agentId)
      if (fresh != null) _state.update { it.copy(routines = fresh) }
      fresh?.firstOrNull { it.id == id }?.templateNewer == null
    }

  fun wake(id: String): Deferred<Boolean> =
    viewModelScope.async {
      val done = api.wake(agentId, id)
      load()
      done
    }
}

/** [earlier] is what the home's "while you were away" block showed and the person has seen: it stays reachable here. */
data class WakeLogState(val wakes: List<Wake>? = null, val loading: Boolean = true, val agent: Agent? = null, val earlier: List<AwayEntry> = emptyList())

/** The log of wakes, for one agent or all, read again while it is open so a run that ends shows how. */
class WakeLogViewModel(
  private val agentId: String?,
  private val api: RoutinesApi = RoutinesApi.of(),
  /** The home's block, for what was already seen there; only the whole log (no [agentId]) lists it. */
  private val away: (suspend () -> AwayBlock?)? = null,
) : ViewModel() {
  private val _state = MutableStateFlow(WakeLogState())
  val state: StateFlow<WakeLogState> = _state

  init {
    agentId?.let { id -> viewModelScope.launch { api.agent(id)?.let { a -> _state.update { it.copy(agent = a) } } } }
    load()
  }

  fun load() {
    viewModelScope.launch {
      val wakes = api.log(agentId)
      val earlier = if (agentId == null) away?.let { runCatching { it() }.getOrNull() }?.earlier else null
      _state.update { s ->
        val log = wakes ?: s.wakes
        s.copy(wakes = log, loading = false, earlier = seenBesidesLog(earlier ?: s.earlier, log.orEmpty()))
      }
    }
  }

  /**
   * Corrects a wake the router caused: "not for this agent" ([to] null) or "send it to [to]". The log is read again, so the
   * row shows the correction as the server kept it, with whether the same notification would now go where the person said.
   */
  fun correct(wake: String, to: String?): Deferred<CorrectionResult?> =
    viewModelScope.async {
      val result = api.correct(wake, to)
      load()
      result
    }
}

/**
 * What "already seen" adds to the log: the home's entries the person saw, less the ones that are a wake the log already
 * lists. A routine's entry is that wake told again (its id is `routine:<wake id>:<status>`, services/src/medra/wake/away.py),
 * so it would show twice; entries from other sources (a turn, a delegated task, an app, a note, a change) stay.
 */
fun seenBesidesLog(earlier: List<AwayEntry>, wakes: List<Wake>): List<AwayEntry> {
  val logged = wakes.mapTo(HashSet()) { it.id }
  return earlier.filterNot { it.source == "routine" && it.id.removePrefix("routine:").substringBeforeLast(':') in logged }
}
