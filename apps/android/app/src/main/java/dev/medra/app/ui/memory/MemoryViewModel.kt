package dev.medra.app.ui.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.LineChange
import dev.medra.app.data.MemoryClient
import dev.medra.app.data.MemoryListing
import dev.medra.app.data.MemoryNote
import dev.medra.app.data.NoteResult
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the memory screens read and change, so they can be tested without a server. */
interface MemoryApi {
  suspend fun listing(agent: String?, lang: String?): MemoryListing?

  suspend fun note(name: String): MemoryNote?

  suspend fun change(name: String, change: LineChange): NoteResult

  companion object {
    fun of(client: MemoryClient = MemoryClient()): MemoryApi =
      object : MemoryApi {
        override suspend fun listing(agent: String?, lang: String?) = client.listing(agent, lang)
        override suspend fun note(name: String) = client.note(name)
        override suspend fun change(name: String, change: LineChange) = client.change(name, change)
      }
  }
}

data class MemoryState(val listing: MemoryListing? = null, val loading: Boolean = true)

/** What Medra knows about the person, by group; from an agent's card, only the notes that agent used. */
class MemoryViewModel(private val agent: String?, private val lang: String?, private val api: MemoryApi = MemoryApi.of()) : ViewModel() {
  private val _state = MutableStateFlow(MemoryState())
  val state: StateFlow<MemoryState> = _state

  init { load() }

  fun load() {
    viewModelScope.launch {
      val listing = api.listing(agent, lang)
      _state.update { it.copy(listing = listing ?: it.listing, loading = false) }
    }
  }
}

/** The key of the line being written at the end of the note, apart from any line's index. */
const val NEW_LINE = -1

/** Why the last change did not go through. */
enum class NoteProblem { Changed, Refused, Unreachable }

data class NoteState(
  val note: MemoryNote? = null,
  val loading: Boolean = true,
  /** The line open for editing, [NEW_LINE] for a new one, or none. */
  val open: Int? = null,
  val problem: NoteProblem? = null,
  val refused: String? = null,
)

/**
 * One note: its lines, each opened in place to be changed or deleted, and a new one added at the end. Each change goes to
 * the server as the person's, and the note shown afterwards is the one the server answered with, so it is what agents read.
 */
class NoteViewModel(private val name: String, focus: Int?, private val api: MemoryApi = MemoryApi.of()) : ViewModel() {
  private val _state = MutableStateFlow(NoteState())
  val state: StateFlow<NoteState> = _state

  /** The line an agent just wrote, from the chat's card: shown marked when the note opens. */
  val focus: Int? = focus

  init { load() }

  fun load() {
    viewModelScope.launch {
      val note = api.note(name)
      _state.update { it.copy(note = note ?: it.note, loading = false) }
    }
  }

  /** Opens a line for editing, or closes it when it is the open one. One at a time. */
  fun toggle(line: Int) = _state.update { it.copy(open = if (it.open == line) null else line, problem = null, refused = null) }

  fun edit(line: Int, text: String): Deferred<Boolean> {
    val was = _state.value.note?.lines?.getOrNull(line)
    return when {
      was == null -> done(false)
      text.isBlank() -> delete(line)
      text == was -> { _state.update { it.copy(open = null) }; done(true) }
      else -> apply(LineChange.Edit(line, text.trim(), was))
    }
  }

  fun delete(line: Int): Deferred<Boolean> {
    val was = _state.value.note?.lines?.getOrNull(line) ?: return done(false)
    return apply(LineChange.Delete(line, was))
  }

  fun add(text: String): Deferred<Boolean> = if (text.isBlank()) done(false) else apply(LineChange.Add(text.trim()))

  private fun done(value: Boolean): Deferred<Boolean> = viewModelScope.async { value }

  private fun apply(change: LineChange): Deferred<Boolean> =
    viewModelScope.async {
      when (val result = api.change(name, change)) {
        is NoteResult.Saved -> { _state.update { it.copy(note = result.note, open = null, problem = null, refused = null) }; true }
        // The note changed meanwhile (an agent wrote, or another phone): it is shown as it is now, and nothing was overwritten.
        is NoteResult.Conflict -> { _state.update { it.copy(note = result.note, open = null, problem = NoteProblem.Changed) }; false }
        is NoteResult.Refused -> { _state.update { it.copy(problem = NoteProblem.Refused, refused = result.why) }; false }
        NoteResult.Unreachable -> { _state.update { it.copy(problem = NoteProblem.Unreachable) }; false }
      }
    }
}
