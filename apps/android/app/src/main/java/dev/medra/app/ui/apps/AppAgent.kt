package dev.medra.app.ui.apps

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.Logged
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiScreen
import dev.medra.app.data.OpenUiSessions
import dev.medra.app.data.ReplySplit
import dev.medra.app.data.Start
import dev.openui.lang.Library
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the app's own agent talks through: a message to it (`POST /apps/{id}/agent`) and its conversation's log. */
interface AppAgentSource {
  suspend fun ask(app: String, message: String, conversation: String?, fresh: Boolean): Start
  fun follow(conversation: String, after: Long, keep: Boolean): Flow<Logged>
}

/** The phone's [AppAgentSource]: the same client the conversations use. */
class PhoneAppAgentSource(private val client: AssistantClient = AssistantClient()) : AppAgentSource {
  override suspend fun ask(app: String, message: String, conversation: String?, fresh: Boolean) = client.askApp(app, message, conversation, fresh)
  override fun follow(conversation: String, after: Long, keep: Boolean) = client.follow(conversation, after, keep)
}

/** One exchange with the app's agent: what the person said and the answer, as it arrives. */
data class AppAgentExchange(
  val said: String,
  val text: String = "",
  val status: String? = null,
  val done: Boolean = false,
  val failed: Boolean = false,
) {
  val words: String get() = ReplySplit.of(text).let { listOf(it.before, it.after).filter(String::isNotBlank).joinToString("\n\n") }
  val code: String? get() = ReplySplit.of(text).code?.takeIf { done && it.isNotBlank() }
}

/**
 * The exchanges of a conversation from its log, in order. A message starts an exchange; its words arrive a piece at a time,
 * a retry starts them again (the model called a tool), a status says what it is doing, and done gives the whole answer.
 */
fun exchangesOf(events: List<AssistantEvent>): List<AppAgentExchange> {
  val out = ArrayList<AppAgentExchange>()
  fun last(change: (AppAgentExchange) -> AppAgentExchange) { if (out.isNotEmpty()) out[out.lastIndex] = change(out.last()) }
  for (e in events) when (e) {
    is AssistantEvent.Message -> out += AppAgentExchange(e.text)
    is AssistantEvent.Delta -> last { it.copy(text = it.text + e.text, status = null) }
    AssistantEvent.Retry -> last { it.copy(text = "") }
    is AssistantEvent.Status -> last { it.copy(status = e.text) }
    is AssistantEvent.Done -> last { it.copy(text = e.text, done = true, status = null) }
    is AssistantEvent.Failed -> last { it.copy(done = true, failed = true, status = null) }
    AssistantEvent.Stopped -> last { it.copy(done = true, status = null) }
    else -> Unit
  }
  return out
}

/** Whether an event of the log changed the app's data, so the page should read it again. */
fun changesApp(event: AssistantEvent): Boolean = event is AssistantEvent.App || event is AssistantEvent.Card || event is AssistantEvent.Done

data class AppAgentState(
  val open: Boolean = false,
  val conversation: String? = null,
  val exchanges: List<AppAgentExchange> = emptyList(),
  /** A message sent and not yet in the log: shown at once as the person's bubble. */
  val pending: String? = null,
  /** The answers' screens, by exchange, when an answer has one. */
  val screens: Map<Int, OpenUiScreen> = emptyMap(),
  val failed: Boolean = false,
) {
  val working: Boolean get() = pending != null || exchanges.lastOrNull()?.done == false
  /** What the sheet shows: the log, then the message on its way. */
  val shown: List<AppAgentExchange> get() = exchanges + listOfNotNull(pending?.let { AppAgentExchange(it) })
}

/**
 * The app's own agent, behind "Ask this app": a compact conversation over the app. It continues the app's latest
 * conversation (the server remembers it) until the person starts a new one. [changed] is told when an answer logged or
 * changed something, so the page reads the app again and its figures change where they are.
 */
class AppAgentViewModel(
  private val app: String,
  private val source: AppAgentSource,
  private val library: suspend () -> Library,
  private val changed: () -> Unit,
) : ViewModel() {
  private val _state = MutableStateFlow(AppAgentState())
  val state: StateFlow<AppAgentState> = _state
  private val events = ArrayList<AssistantEvent>()
  private var seen = 0L
  private var following: Job? = null
  private var fresh = false

  /** Opens the sheet on [conversation], the app's latest, reading what was said in it before. */
  fun open(conversation: String?) {
    _state.update { it.copy(open = true) }
    if (conversation == null || conversation == _state.value.conversation || fresh) return
    _state.update { it.copy(conversation = conversation) }
    events.clear()
    seen = 0
    follow(conversation, keep = false, live = false)
  }

  fun close() = _state.update { it.copy(open = false) }

  /** Starts a new conversation with the app's agent: the next message goes to it. */
  fun startOver() {
    following?.cancel()
    events.clear()
    seen = 0
    fresh = true
    _state.update { AppAgentState(open = it.open) }
  }

  /** Sends a message; false when there is nothing to send or an answer is on its way. */
  fun send(text: String): Boolean {
    if (text.isBlank() || _state.value.working) return false
    _state.update { it.copy(pending = text, failed = false) }
    viewModelScope.launch {
      when (val started = source.ask(app, text, _state.value.conversation, fresh)) {
        is Start.Ok -> {
          fresh = false
          if (started.started.conversation != _state.value.conversation) {
            events.clear()
            seen = 0
          }
          _state.update { it.copy(conversation = started.started.conversation) }
          follow(started.started.conversation, keep = true, live = true)
        }
        else -> _state.update { it.copy(pending = null, failed = true) }
      }
    }
    return true
  }

  private fun follow(conversation: String, keep: Boolean, live: Boolean) {
    following?.cancel()
    following = viewModelScope.launch {
      try {
        source.follow(conversation, seen, keep).collect { logged ->
          seen = logged.seq
          events += logged.event
          val pending = _state.value.pending.takeUnless { logged.event is AssistantEvent.Message }
          _state.update { it.copy(exchanges = exchangesOf(events), pending = pending) }
          if (logged.event is AssistantEvent.Done) screens()
          if (live && changesApp(logged.event)) changed()
        }
      } catch (e: java.io.IOException) {
        _state.update { it.copy(failed = true, pending = null) }
      }
    }
  }

  /** The screen of each finished answer that has one, read once. */
  private suspend fun screens() {
    val lib = library()
    val made = _state.value.screens.toMutableMap()
    _state.value.exchanges.forEachIndexed { i, ex ->
      val code = ex.code ?: return@forEachIndexed
      if (i in made) return@forEachIndexed
      val session = OpenUiSessions.open(lib, null) { }
      session.push(code)
      session.end()
      made[i] = OpenUiMapper.screen(session)
    }
    _state.update { it.copy(screens = made) }
  }
}
