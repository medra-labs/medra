package dev.medra.app.ui.chat

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.R
import dev.medra.app.data.AgentFace
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.Conversation
import dev.medra.app.data.ConversationStore
import dev.medra.app.data.StoredTurn
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiScreen
import dev.medra.app.data.ReplySplit
import dev.medra.app.data.Turn
import dev.openui.lang.Editing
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
  /** What the assistant is doing while it works, until words or a screen arrive. */
  val status: String? = null,
  /** A question to the person that the turn waits on. */
  val asking: AssistantEvent.Ask? = null,
  val working: Boolean = true,
  val failure: String? = null,
)

/** What the model is given of the conversation so far: only exchanges that were answered. */
internal fun historyOf(turns: List<ChatTurn>): List<Turn> = turns.filter { it.text.isNotEmpty() }.flatMap { listOf(Turn("user", it.said), Turn("assistant", it.text)) }

class ChatViewModel(
  private val context: Context,
  /** The conversation to continue, or null to start a new one. */
  conversationId: String? = null,
  private val store: ConversationStore = ConversationStore(context),
  private val client: AssistantClient = AssistantClient(),
) : ViewModel() {
  private var id: String? = conversationId
  private val _turns = MutableStateFlow<List<ChatTurn>>(emptyList())
  val turns: StateFlow<List<ChatTurn>> = _turns

  private val sessions = HashMap<Int, Session>()
  private var library: Library? = null
  private var running: Job? = null

  /** The header shows at once with the app's own face, and takes the agent's when the backend answers. Without a backend it still has its back arrow. */
  private val _agent = MutableStateFlow(AgentFace("", context.getString(R.string.app_name), "sparkles", ""))
  val agent: StateFlow<AgentFace> = _agent

  init {
    viewModelScope.launch { client.agent()?.let { _agent.value = it } }
    // An earlier conversation comes back as the person's words and the assistant's text, and the screens are read again from the text.
    conversationId?.let { saved ->
      viewModelScope.launch {
        val conversation = withContext(Dispatchers.IO) { store.load(saved) } ?: return@launch
        val lib = library()
        _turns.value = conversation.turns.map { ChatTurn(it.said, text = it.text, working = false) }
        conversation.turns.forEachIndexed { i, turn -> show(i, lib, turn.text, final = true) }
      }
    }
  }

  /** Keeps what has been said so far. Only turns that finished are kept. */
  private fun persist() {
    val done = _turns.value.filter { !it.working && it.text.isNotEmpty() }
    if (done.isEmpty()) return
    val key = id ?: System.currentTimeMillis().toString().also { id = it }
    val face = _agent.value
    val conversation = Conversation(key, done.first().said.take(48), System.currentTimeMillis(), face.name, face.icon, done.map { StoredTurn(it.said, it.text) })
    viewModelScope.launch(Dispatchers.IO) { store.save(conversation) }
  }

  /** Whether a message can be sent now: not blank, and no answer is still being written. */
  fun canSend(message: String): Boolean = message.isNotBlank() && _turns.value.none { it.working }

  /** Sends the message and says whether it was taken, so the bar keeps what the person wrote when it was not. */
  fun send(message: String): Boolean {
    if (!canSend(message)) return false
    val index = _turns.value.size
    val history = historyOf(_turns.value)
    _turns.update { it + ChatTurn(message) }
    running = viewModelScope.launch {
      val lib = library()
      var text = ""
      client.chat(message, history).collect { event ->
        when (event) {
          is AssistantEvent.Delta -> { text += event.text; show(index, lib, text, final = false) }
          AssistantEvent.Retry -> { text = ""; show(index, lib, text, final = false) }
          is AssistantEvent.Status -> change(index) { it.copy(status = event.text, asking = null) }
          is AssistantEvent.Ask -> change(index) { it.copy(asking = event) }
          is AssistantEvent.Done -> { show(index, lib, event.text, final = true); change(index) { it.copy(text = event.text, status = null, asking = null, working = false) }; persist() }
          is AssistantEvent.Failed -> change(index) { it.copy(failure = event.message ?: context.getString(R.string.no_answer), status = null, asking = null, working = false) }
        }
      }
      change(index) { it.copy(working = false) }
    }
    return true
  }

  /** Words go on the page as they arrive, and the screen inside the fence is read again with what has come so far. */
  private fun show(index: Int, lib: Library, text: String, final: Boolean) {
    val parts = ReplySplit.of(text)
    val screen = parts.code?.let { code ->
      // A button the person presses with an action tells the model, and the screen changes where it is.
      val session = Session(lib, onEvent = { if (it.type == "continue_conversation") interact(index, it.humanFriendlyMessage) })
      session.push(code)
      if (final) session.end()
      sessions[index] = session
      OpenUiMapper.screen(session)
    } ?: OpenUiScreen(null, emptyList())
    change(index) { it.copy(before = parts.before, screen = screen, after = parts.after) }
  }

  /**
   * The person acted inside a screen. Nothing is written in the thread: the model is told what they chose, and
   * the screen of that turn changes where it is, once the model's patch has finished arriving.
   */
  fun interact(index: Int, chose: String) {
    if (_turns.value.any { it.working }) return
    val turn = _turns.value.getOrNull(index) ?: return
    val code = ReplySplit.of(turn.text).code ?: return
    val history = historyOf(_turns.value.take(index + 1))
    change(index) { it.copy(working = true, failure = null) }
    running = viewModelScope.launch {
      val lib = library()
      var answer: String? = null
      client.chat("The person chose: $chose", history, edit = true).collect { event ->
        when (event) {
          is AssistantEvent.Done -> answer = event.text
          is AssistantEvent.Status -> change(index) { it.copy(status = event.text, asking = null) }
          is AssistantEvent.Ask -> change(index) { it.copy(asking = event) }
          is AssistantEvent.Failed -> change(index) { it.copy(failure = event.message ?: context.getString(R.string.no_answer)) }
          else -> Unit
        }
      }
      answer?.let { reply ->
        val patch = ReplySplit.of(reply)
        val now = _turns.value[index]
        val merged = patch.code?.let { Editing.merge(code, it, lib) } ?: code
        val text = listOf(patch.before.ifEmpty { now.before }, "```openui-lang\n$merged\n```", patch.after.ifEmpty { now.after }).filter { it.isNotEmpty() }.joinToString("\n\n")
        show(index, lib, text, final = true)
        change(index) { it.copy(text = text) }
      }
      change(index) { it.copy(working = false) }
      persist()
    }
  }

  private suspend fun library(): Library =
    library ?: withContext(Dispatchers.IO) { Library.parse(context.assets.open("openui/library.json").bufferedReader().use { it.readText() }) }.also { library = it }

  /** The person answered a question the assistant is waiting on. */
  fun answer(index: Int, allow: Boolean) {
    val ask = _turns.value.getOrNull(index)?.asking ?: return
    change(index) { it.copy(asking = null, status = if (allow) it.status else null) }
    viewModelScope.launch { client.answer(ask.id, allow) }
  }

  /** The person pressed a piece of an earlier screen. */
  fun tap(turn: Int, statement: String) { sessions[turn]?.click(statement) }

  private fun change(index: Int, edit: (ChatTurn) -> ChatTurn) = _turns.update { list -> list.mapIndexed { i, t -> if (i == index) edit(t) else t } }
}
