package dev.medra.app.ui.models

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.ModelRole
import dev.medra.app.data.ModelsClient
import dev.medra.app.data.ModelsListing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the Models screen reads and changes, so it can be tested without a server. */
interface ModelsApi {
  suspend fun list(): ModelsListing?

  suspend fun choose(role: String, model: String?): ModelRole?

  companion object {
    fun of(client: ModelsClient = ModelsClient()): ModelsApi =
      object : ModelsApi {
        override suspend fun list() = client.list()
        override suspend fun choose(role: String, model: String?) = client.choose(role, model)
      }
  }
}

data class ModelsState(
  /** Null until the server answered, and when it could not be reached. */
  val listing: ModelsListing? = null,
  val loading: Boolean = true,
  /** The role open for choosing, or none. One at a time. */
  val open: String? = null,
  /** The role whose last choice the server did not keep. */
  val failed: String? = null,
)

/** The roles and their models; a choice is shown as the server read it back, never as the phone guessed it. */
class ModelsViewModel(private val api: ModelsApi = ModelsApi.of()) : ViewModel() {
  private val _state = MutableStateFlow(ModelsState())
  val state: StateFlow<ModelsState> = _state

  init {
    load()
  }

  fun load() {
    viewModelScope.launch {
      val listing = api.list()
      _state.update { it.copy(listing = listing ?: it.listing, loading = false) }
    }
  }

  fun toggle(role: String) = _state.update { it.copy(open = if (it.open == role) null else role, failed = null) }

  fun choose(role: String, model: String?) {
    viewModelScope.launch {
      val saved = api.choose(role, model)
      _state.update { s ->
        if (saved == null) s.copy(failed = role)
        else s.copy(listing = s.listing?.copy(roles = s.listing.roles.map { if (it.id == saved.id) saved else it }), failed = null)
      }
    }
  }
}
