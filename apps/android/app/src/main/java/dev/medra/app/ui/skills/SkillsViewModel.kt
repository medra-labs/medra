package dev.medra.app.ui.skills

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.Agent
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.Skill
import dev.medra.app.data.SkillAnswer
import dev.medra.app.data.SkillsClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the skills screens can do, so their tests can stand in for the server. */
interface SkillsApi {
  suspend fun list(): List<Skill>?

  suspend fun get(name: String): Skill?

  suspend fun write(name: String, description: String, body: String): SkillAnswer

  suspend fun archive(name: String): Boolean

  suspend fun agents(): List<Agent>?

  companion object {
    fun of(client: SkillsClient = SkillsClient(), agents: AgentsClient = AgentsClient()): SkillsApi =
      object : SkillsApi {
        override suspend fun list() = client.list()

        override suspend fun get(name: String) = client.get(name)

        override suspend fun write(name: String, description: String, body: String) = client.write(name, description, body)

        override suspend fun archive(name: String) = client.archive(name)

        override suspend fun agents() = agents.list()
      }
  }
}

data class SkillsState(
  /** Null until the first answer, and when the server cannot be reached. Archived ones are left out. */
  val skills: List<Skill>? = null,
  val loading: Boolean = true,
  /** The person's agents by id, to say who has each skill. */
  val agents: Map<String, Agent> = emptyMap(),
)

/** Ajustes → Habilidades: every skill the agents can have, read again each time the screen is shown. */
class SkillsViewModel(private val api: SkillsApi = SkillsApi.of()) : ViewModel() {
  private val _state = MutableStateFlow(SkillsState())
  val state: StateFlow<SkillsState> = _state

  init {
    load()
  }

  fun load() {
    viewModelScope.launch {
      val skills = api.list()
      _state.update { it.copy(skills = skills?.filter { s -> !s.archived } ?: it.skills, loading = false) }
      api.agents()?.let { all -> _state.update { it.copy(agents = all.filter { a -> a.hired }.associateBy { a -> a.id }) } }
    }
  }
}

/** Why a skill was not saved, for the line under the fields. */
enum class SkillProblem { NoName, Empty, Refused, Unreachable }

data class SkillPageState(
  /** The skill as the server keeps it; null for a new one, or until it is read. */
  val skill: Skill? = null,
  val loading: Boolean = false,
  val missing: Boolean = false,
  val problem: SkillProblem? = null,
  /** What the server said when it did not keep it. */
  val refused: String? = null,
)

/** One skill to read and edit, or a new one when [name] is null. Saving writes it through the server's change book. */
class SkillPageViewModel(private val name: String?, private val api: SkillsApi = SkillsApi.of()) : ViewModel() {
  private val _state = MutableStateFlow(SkillPageState(loading = name != null))
  val state: StateFlow<SkillPageState> = _state

  init {
    if (name != null) {
      viewModelScope.launch {
        val skill = api.get(name)
        _state.update { it.copy(skill = skill, loading = false, missing = skill == null) }
      }
    }
  }

  /**
   * Saves what the fields say. A new skill takes its name from what was typed ([SkillsClient.nameOf]). True once the
   * server kept it, and the page then shows the skill as the server read it back.
   */
  suspend fun save(typedName: String, description: String, body: String): Boolean {
    val kept = _state.value.skill
    val key = kept?.name ?: SkillsClient.nameOf(typedName)
    val problem = when {
      key.isEmpty() -> SkillProblem.NoName
      description.isBlank() || body.isBlank() -> SkillProblem.Empty
      else -> null
    }
    if (problem != null) {
      _state.update { it.copy(problem = problem, refused = null) }
      return false
    }
    return when (val answer = api.write(key, description.trim(), body.trim())) {
      is SkillAnswer.Kept -> { _state.update { it.copy(skill = answer.skill, problem = null, refused = null, missing = false) }; true }
      is SkillAnswer.Refused -> { _state.update { it.copy(problem = SkillProblem.Refused, refused = answer.why) }; false }
      SkillAnswer.Unreachable -> { _state.update { it.copy(problem = SkillProblem.Unreachable, refused = null) }; false }
    }
  }

  /** Archives the skill: no agent sees it any more. True once the server did it. */
  suspend fun archive(): Boolean {
    val skill = _state.value.skill ?: return false
    val done = api.archive(skill.name)
    if (!done) _state.update { it.copy(problem = SkillProblem.Unreachable) }
    return done
  }
}
