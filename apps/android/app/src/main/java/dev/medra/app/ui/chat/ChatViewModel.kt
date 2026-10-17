package dev.medra.app.ui.chat

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiScreen
import dev.medra.app.data.Turn
import dev.openui.lang.Library
import dev.openui.lang.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One exchange: what the person said and the screen the assistant is writing for it. */
data class ChatTurn(
  val said: String,
  val screen: OpenUiScreen = OpenUiScreen(null, emptyList()),
  val text: String = "",
  val working: Boolean = true,
  val failure: String? = null,
)

class ChatViewModel(
  private val context: Context,
  private val client: AssistantClient = AssistantClient(),
) : ViewModel() {
  private val _turns = MutableStateFlow<List<ChatTurn>>(emptyList())
  val turns: StateFlow<List<ChatTurn>> = _turns

  private val sessions = HashMap<Int, Session>()
  private var library: Library? = null
  private var running: Job? = null

  fun send(message: String) {
    if (message.isBlank() || _turns.value.lastOrNull()?.working == true) return
    val index = _turns.value.size
    val history = _turns.value.flatMap { listOf(Turn("user", it.said), Turn("assistant", it.text)) }
    _turns.update { it + ChatTurn(message) }
    running = viewModelScope.launch {
      val lib = library ?: withContext(Dispatchers.IO) { Library.parse(context.assets.open("openui/library.json").bufferedReader().use { it.readText() }) }.also { library = it }
      // A button the person presses sends its message as their next words.
      var session = newSession(lib, index)
      client.chat(message, history).collect { event ->
        when (event) {
          is AssistantEvent.Delta -> { session.push(event.text); change(index) { it.copy(screen = OpenUiMapper.screen(session)) } }
          AssistantEvent.Retry -> { session = newSession(lib, index); change(index) { it.copy(screen = OpenUiScreen(null, emptyList())) } }
          is AssistantEvent.Done -> { session.end(); change(index) { it.copy(screen = OpenUiMapper.screen(session), text = event.text, working = false) } }
          is AssistantEvent.Failed -> change(index) { it.copy(failure = event.message, working = false) }
        }
      }
      change(index) { it.copy(working = false) }
    }
  }

  /** The person pressed a piece of an earlier screen. */
  fun tap(turn: Int, statement: String) { sessions[turn]?.click(statement) }

  private fun newSession(lib: Library, index: Int): Session =
    Session(lib, onEvent = { if (it.type == "continue_conversation") send(it.humanFriendlyMessage) }).also { sessions[index] = it }

  private fun change(index: Int, edit: (ChatTurn) -> ChatTurn) = _turns.update { list -> list.mapIndexed { i, t -> if (i == index) edit(t) else t } }
}
