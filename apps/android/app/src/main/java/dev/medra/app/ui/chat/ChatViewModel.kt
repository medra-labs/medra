package dev.medra.app.ui.chat

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.AgentFace
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiScreen
import dev.medra.app.data.ReplySplit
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
  /** The words before the screen, the screen, and the words after it. */
  val before: String = "",
  val screen: OpenUiScreen = OpenUiScreen(null, emptyList()),
  val after: String = "",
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

  private val _agent = MutableStateFlow<AgentFace?>(null)
  val agent: StateFlow<AgentFace?> = _agent

  init { viewModelScope.launch { _agent.value = client.agent() } }

  fun send(message: String) {
    if (message.isBlank() || _turns.value.lastOrNull()?.working == true) return
    val index = _turns.value.size
    val history = _turns.value.flatMap { listOf(Turn("user", it.said), Turn("assistant", it.text)) }
    _turns.update { it + ChatTurn(message) }
    running = viewModelScope.launch {
      val lib = library ?: withContext(Dispatchers.IO) { Library.parse(context.assets.open("openui/library.json").bufferedReader().use { it.readText() }) }.also { library = it }
      var text = ""
      client.chat(message, history).collect { event ->
        when (event) {
          is AssistantEvent.Delta -> { text += event.text; show(index, lib, text, final = false) }
          AssistantEvent.Retry -> { text = ""; show(index, lib, text, final = false) }
          is AssistantEvent.Done -> { show(index, lib, event.text, final = true); change(index) { it.copy(text = event.text, working = false) } }
          is AssistantEvent.Failed -> change(index) { it.copy(failure = event.message, working = false) }
        }
      }
      change(index) { it.copy(working = false) }
    }
  }

  /** Words go on the page as they arrive, and the screen inside the fence is read again with what has come so far. */
  private fun show(index: Int, lib: Library, text: String, final: Boolean) {
    val parts = ReplySplit.of(text)
    val screen = parts.code?.let { code ->
      // A button the person presses sends its message as their next words.
      val session = Session(lib, onEvent = { if (it.type == "continue_conversation") send(it.humanFriendlyMessage) })
      session.push(code)
      if (final) session.end()
      sessions[index] = session
      OpenUiMapper.screen(session)
    } ?: OpenUiScreen(null, emptyList())
    change(index) { it.copy(before = parts.before, screen = screen, after = parts.after) }
  }

  /** The person pressed a piece of an earlier screen. */
  fun tap(turn: Int, statement: String) { sessions[turn]?.click(statement) }

  private fun change(index: Int, edit: (ChatTurn) -> ChatTurn) = _turns.update { list -> list.mapIndexed { i, t -> if (i == index) edit(t) else t } }
}
