package dev.medra.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.ServerSetting
import dev.medra.app.data.ServerSettingsClient
import dev.medra.app.data.SettingChange
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

/** What the Advanced section reads and changes, so it can be tested without a server. */
interface ServerSettingsApi {
  suspend fun list(): List<ServerSetting>?

  suspend fun change(name: String, value: JsonElement): SettingChange

  companion object {
    fun of(client: ServerSettingsClient = ServerSettingsClient()): ServerSettingsApi =
      object : ServerSettingsApi {
        override suspend fun list() = client.list()?.settings
        override suspend fun change(name: String, value: JsonElement) = client.change(name, value)
      }
  }
}

data class AdvancedState(
  /** Null until the server answered, and when it could not be reached. */
  val settings: List<ServerSetting>? = null,
  val loading: Boolean = true,
  /** The setting open for changing, one at a time. */
  val open: String? = null,
  /** The setting whose last change was not kept, and the server's words for why (empty when it could not be reached). */
  val failed: Pair<String, String>? = null,
)

/** Every setting of the person's server; a change is shown as the server read it back, never as the phone guessed it. */
class AdvancedViewModel(private val api: ServerSettingsApi = ServerSettingsApi.of(), focus: String? = null) : ViewModel() {
  private val _state = MutableStateFlow(AdvancedState(open = focus))
  val state: StateFlow<AdvancedState> = _state

  init {
    load()
  }

  fun load() {
    viewModelScope.launch {
      val settings = api.list()
      _state.update { it.copy(settings = settings ?: it.settings, loading = false) }
    }
  }

  fun toggle(name: String) = _state.update { it.copy(open = if (it.open == name) null else name, failed = null) }

  /** Keeps [value] for [name]. True when the server kept it; the row then shows what it read back. */
  suspend fun change(name: String, value: JsonElement, close: Boolean = true): Boolean {
    val answer = api.change(name, value)
    _state.update { s ->
      when (answer) {
        is SettingChange.Kept -> s.copy(settings = s.settings?.map { if (it.name == answer.setting.name) answer.setting else it }, failed = null, open = if (close && s.open == name) null else s.open)
        is SettingChange.Refused -> s.copy(failed = name to answer.message)
        SettingChange.Unreachable -> s.copy(failed = name to "")
      }
    }
    return answer is SettingChange.Kept
  }

  /** A switch or a choice is kept as soon as it is tapped. */
  fun pick(name: String, value: JsonElement) {
    viewModelScope.launch { change(name, value, close = false) }
  }
}
