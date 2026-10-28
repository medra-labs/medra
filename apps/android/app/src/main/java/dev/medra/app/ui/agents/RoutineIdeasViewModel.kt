package dev.medra.app.ui.agents

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.AppEntry
import dev.medra.app.data.EntitySource
import dev.medra.app.data.HomeEntitiesClient
import dev.medra.app.data.HomeEntity
import dev.medra.app.data.PackageManagerApps
import dev.medra.app.data.PhoneChoices
import dev.medra.app.data.Routine
import dev.medra.app.data.RoutineIdea
import dev.medra.app.data.RoutineIdeas
import dev.medra.app.data.RoutineResult
import dev.medra.app.data.RoutinesClient
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

/** What "Ideas de rutinas" reads and makes, so it can be tested without a server or a phone. */
interface IdeasApi {
  /** Tells the server what the phone has granted now, so an idea's needs are read against today's permissions. */
  suspend fun tellGrants() {}

  suspend fun ideas(): RoutineIdeas?

  suspend fun fromTemplate(body: String): RoutineResult

  suspend fun devices(): List<HomeEntity>? = null

  suspend fun apps(): List<AppEntry> = emptyList()

  suspend fun calendars(): List<String> = emptyList()

  fun bluetooth(): List<String> = emptyList()

  fun wifi(): List<String> = emptyList()

  /** The person's apps routines fill (the `filled` template), by id and name, for a filled-app slot. */
  suspend fun filledApps(): List<Pair<String, String>> = emptyList()

  companion object {
    fun of(context: Context, client: RoutinesClient = RoutinesClient(), home: EntitySource = HomeEntitiesClient()): IdeasApi {
      val app = context.applicationContext
      return object : IdeasApi {
        override suspend fun tellGrants() { dev.medra.app.routines.RoutineWatch.refresh(app) }
        override suspend fun ideas() = client.ideas()
        override suspend fun fromTemplate(body: String) = client.fromTemplate(body)
        override suspend fun devices() = home.entities()
        override suspend fun apps() = PackageManagerApps(app).launchable()
        override suspend fun calendars() = PhoneChoices.calendars(app)
        override fun bluetooth() = PhoneChoices.bluetooth(app)
        override fun wifi() = PhoneChoices.wifi(app)
        // The home's Tu día goes by HOME_DAY, as the server's ideas name it, so it is listed once.
        override suspend fun filledApps(): List<Pair<String, String>> {
          val day = dev.medra.app.data.WidgetsClient().list()?.home?.firstOrNull { it.key == "day" }?.app
          return dev.medra.app.data.MedraAppsClient().list()?.filter { it.template == "filled" }?.map { (if (it.id == day) HOME_DAY else it.id) to it.name }.orEmpty()
        }
      }
    }
  }
}

data class IdeasState(
  /** Null until the server answered, and when it could not be reached. */
  val ideas: List<RoutineIdea>? = null,
  val loading: Boolean = true,
  /** The person's places by name, for a place slot. */
  val places: List<String> = emptyList(),
  /** The idea open in place, by id. */
  val open: String? = null,
  /** The values chosen so far, by idea and slot. */
  val values: Map<String, Map<String, JsonElement>> = emptyMap(),
  /** What the server said when it refused the last draft. */
  val refused: String? = null,
  val choices: SlotChoices = SlotChoices(),
)

/** "Ideas de rutinas": the templates in their order, one open at a time with its slots, filled into a paused draft. */
class RoutineIdeasViewModel(private val api: IdeasApi) : ViewModel() {
  private val _state = MutableStateFlow(IdeasState())
  val state: StateFlow<IdeasState> = _state

  /**
   * Reads the ideas again after telling the server what the phone has granted. The screen calls it each time it comes
   * back to the front, so a permission given from "Abrir el ajuste" (or anywhere else) moves its ideas up at once.
   */
  fun load() {
    viewModelScope.launch {
      runCatching { api.tellGrants() }
      val found = api.ideas()
      _state.update { it.copy(ideas = found?.ideas ?: it.ideas, places = found?.places ?: it.places, loading = false) }
    }
  }

  /** Opens an idea in place with its defaults, and reads what its slots pick from; or closes it when it is the open one. */
  fun toggle(id: String) {
    val idea = _state.value.ideas?.firstOrNull { it.id == id } ?: return
    if (_state.value.open == id) return _state.update { it.copy(open = null, refused = null) }
    _state.update { s -> s.copy(open = id, refused = null, values = if (id in s.values) s.values else s.values + (id to startValues(idea))) }
    loadChoices(idea)
  }

  fun set(id: String, slot: String, value: JsonElement?) =
    _state.update { s ->
      val now = s.values[id].orEmpty()
      s.copy(values = s.values + (id to if (value == null) now - slot else now + (slot to value)))
    }

  /** Each slot's problem now, for the open idea. */
  fun problems(idea: RoutineIdea): Map<String, SlotProblem> = slotProblems(idea, _state.value.values[idea.id].orEmpty(), _state.value.places)

  /** Saves the idea as a paused draft; answers the routine the server keeps, or null (the refusal is in the state). */
  fun save(id: String): Deferred<Routine?> =
    viewModelScope.async {
      val idea = _state.value.ideas?.firstOrNull { it.id == id } ?: return@async null
      if (problems(idea).isNotEmpty()) return@async null
      when (val result = api.fromTemplate(templateBody(idea, _state.value.values[id].orEmpty()))) {
        is RoutineResult.Saved -> result.routine.also { _state.update { it.copy(refused = null) } }.takeIf { it.paused }
        is RoutineResult.Refused -> { _state.update { it.copy(refused = result.why) }; null }
        RoutineResult.Unreachable -> null
      }
    }

  private fun loadChoices(idea: RoutineIdea) {
    val kinds = idea.slots.mapNotNull { SlotKind.of(it.type) }.toSet()
    val c = _state.value.choices
    viewModelScope.launch {
      if (SlotKind.Device in kinds && c.devices == null) api.devices().orEmpty().let { d -> _state.update { it.copy(choices = it.choices.copy(devices = d)) } }
      if (SlotKind.App in kinds && c.apps == null) api.apps().let { a -> _state.update { it.copy(choices = it.choices.copy(apps = a)) } }
      if (SlotKind.Calendar in kinds && c.calendars == null) api.calendars().let { a -> _state.update { it.copy(choices = it.choices.copy(calendars = a)) } }
      if (SlotKind.Bluetooth in kinds && c.bluetooth == null) api.bluetooth().let { a -> _state.update { it.copy(choices = it.choices.copy(bluetooth = a)) } }
      if (SlotKind.Wifi in kinds && c.wifi == null) api.wifi().let { a -> _state.update { it.copy(choices = it.choices.copy(wifi = a)) } }
      if (SlotKind.FilledApp in kinds && c.filledApps == null) api.filledApps().let { a -> _state.update { it.copy(choices = it.choices.copy(filledApps = a)) } }
    }
  }
}
