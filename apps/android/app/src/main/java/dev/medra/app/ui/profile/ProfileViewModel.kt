package dev.medra.app.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.PreferenceSaved
import dev.medra.app.data.ProfileClient
import dev.medra.app.data.ProfileListing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the profile screen reads and changes, so it can be tested without a server. */
interface ProfileApi {
  suspend fun read(): ProfileListing?

  suspend fun set(id: String, value: String?): PreferenceSaved?

  companion object {
    fun of(client: ProfileClient = ProfileClient()): ProfileApi =
      object : ProfileApi {
        override suspend fun read() = client.read()
        override suspend fun set(id: String, value: String?) = client.set(id, value)
      }
  }
}

data class ProfileState(
  /** Null until the server answered, and when it could not be reached. */
  val listing: ProfileListing? = null,
  val loading: Boolean = true,
  /** The preference open for changing, or none. One at a time. */
  val open: String? = null,
  /** The preference whose last change the server did not keep. */
  val failed: String? = null,
)

/** The person's profile; a change is shown as the server read it back, never as the phone guessed it. */
class ProfileViewModel(private val api: ProfileApi = ProfileApi.of()) : ViewModel() {
  private val _state = MutableStateFlow(ProfileState())
  val state: StateFlow<ProfileState> = _state

  init {
    load()
  }

  fun load() {
    viewModelScope.launch {
      val listing = api.read()
      _state.update { it.copy(listing = listing ?: it.listing, loading = false) }
    }
  }

  fun toggle(id: String) = _state.update { it.copy(open = if (it.open == id) null else id, failed = null) }

  fun close() = _state.update { it.copy(open = null) }

  /**
   * Keeps [value] (null or blank forgets it). True when the server kept it; the screen then shows what it stored, and a
   * text's editor folds back ([close]). A choice stays open, so the chosen tone is seen to move.
   */
  suspend fun save(id: String, value: String?, close: Boolean = true): Boolean {
    val saved = api.set(id, value?.takeIf { it.isNotBlank() })
    _state.update { s ->
      if (saved == null) s.copy(failed = id)
      else s.copy(listing = s.listing?.copy(preferences = s.listing.preferences.map { if (it.id == saved.preference.id) saved.preference else it }, prompt = saved.prompt), open = if (close && s.open == id) null else s.open, failed = null)
    }
    return saved != null
  }

  /** A choice is kept as soon as it is tapped. */
  fun choose(id: String, value: String?) {
    viewModelScope.launch { save(id, value, close = false) }
  }
}
