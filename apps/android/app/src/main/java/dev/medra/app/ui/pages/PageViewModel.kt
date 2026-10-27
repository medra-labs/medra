package dev.medra.app.ui.pages

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.GeneratedPage
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiScreen
import dev.medra.app.data.OpenUiSessions
import dev.medra.app.data.PageAsk
import dev.medra.app.data.PageEvent
import dev.medra.app.data.PagePlace
import dev.medra.app.data.PagesClient
import dev.medra.app.data.ReplySplit
import dev.medra.app.data.StreamProgress
import dev.medra.app.data.Held
import dev.medra.app.data.Stale
import dev.medra.app.data.holdOnRetry
import dev.medra.app.data.steadyScreen
import dev.medra.app.data.whileHeld
import dev.medra.app.data.streamProgress
import dev.openui.lang.Library
import dev.openui.lang.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A page as it is being written or as it was kept: its words before and after the screen, the screen, and how it goes. */
data class PageState(
  val title: String,
  val id: String? = null,
  val text: String = "",
  val before: String = "",
  val screen: OpenUiScreen = OpenUiScreen(null, emptyList()),
  val after: String = "",
  val status: String? = null,
  val working: Boolean = true,
  /** The page could not be written; trying again writes it again. */
  val failed: Boolean = false,
  /** It came whole from what the server kept, so it arrives without motion. */
  val cached: Boolean = false,
  /** While it is written: how many of the pieces its screen names are on screen, for the status line to count. */
  val progress: StreamProgress? = null,
  /** What showed when the server began the page again (data/Held.kt): it stays until the new text replaces it. */
  val held: Held? = null,
  /** Which of what shows is still held, and so marked as being fixed while the page is written. */
  val stale: Stale = Stale(),
)

/**
 * One page opened by a tap (docs/DECISIONS.md, "Tapping opens a page"). It asks the server for it and reads it as it is
 * written, with the same reader as the chat. A tap inside it on something that carries `@Open` asks for the next page
 * ([next]), and one that asks the agent goes back to the conversation as its next message ([asks]).
 */
class PageViewModel(
  private val context: Context,
  private val key: GeneratedPage,
  private val client: PagesClient = PagesClient(),
  /** Where the text comes from when it is not a page of a conversation: a glance at a selection (ui/selection/Glance.kt). */
  private val source: (() -> kotlinx.coroutines.flow.Flow<PageEvent>)? = null,
) : ViewModel() {
  private val _state = MutableStateFlow(PageState(key.title))
  val state: StateFlow<PageState> = _state

  private val _next = MutableSharedFlow<GeneratedPage>(extraBufferCapacity = 2)
  val next: SharedFlow<GeneratedPage> = _next

  private val _asks = MutableSharedFlow<String>(extraBufferCapacity = 2)
  val asks: SharedFlow<String> = _asks

  private var library: Library? = null
  private var session: Session? = null
  private var reading: Job? = null
  private var showing: Job? = null

  /** The text the screen was last read from, so only a text that grew from it is kept steady (a retry starts again). */
  private var shownText = ""

  init {
    read()
  }

  /** Reads the page again after it failed: the server writes it again, since it kept no page for that tap. */
  fun retry() {
    if (_state.value.working) return
    _state.value = PageState(key.title)
    session = null
    read()
  }

  /** A tap on the piece or item [address] of the page's screen. */
  fun tap(address: String) {
    session?.let { OpenUiSessions.click(it, address) }
  }

  private fun read() {
    reading?.cancel()
    reading = viewModelScope.launch {
      val started = SystemClock.elapsedRealtime()
      var firstPiece = -1L
      val events = source?.invoke() ?: key.page?.let { client.read(key.conversation, it) }
        ?: client.open(PagePlace(key.conversation, key.turn, key.parent), PageAsk(key.title, key.what, PagesClient.contextOf(key.context)), key.agent)
      var ended = false
      events.collect { event ->
        when (event) {
          is PageEvent.Opened -> _state.update { it.copy(id = event.id, title = event.title.ifBlank { it.title }, cached = event.cached) }
          is PageEvent.Delta -> {
            _state.update { it.copy(text = it.text + event.text, status = null) }
            if (firstPiece < 0 && "```openui-lang" in _state.value.text && _state.value.text.substringAfter("```openui-lang").contains('(')) firstPiece = SystemClock.elapsedRealtime() - started
            showSoon()
          }
          // What showed stays, whatever the cause, until the new text replaces it (data/Held.kt).
          is PageEvent.Retry -> { _state.update { it.copy(text = "", held = holdOnRetry(event.cause, Held(it.before, it.screen, it.after), it.held)) }; show(final = false) }
          is PageEvent.Status -> _state.update { it.copy(status = event.text) }
          is PageEvent.Done -> {
            ended = true
            _state.update { it.copy(text = event.text, working = false, status = null, held = null, stale = Stale()) }
            show(final = true)
            val whole = SystemClock.elapsedRealtime() - started
            // Measured on the phone: how long until the first piece shows and until the page is whole (docs/DECISIONS.md).
            Log.i("MedraPage", "page ${_state.value.id} \"${key.title}\" cached=${_state.value.cached} first_piece_ms=${if (firstPiece < 0) whole else firstPiece} whole_ms=$whole")
          }
          is PageEvent.Failed -> { ended = true; _state.update { it.copy(working = false, failed = true, status = null) } }
        }
      }
      if (!ended) _state.update { it.copy(working = false, failed = true, status = null) }
    }
  }

  private fun showSoon() {
    if (showing?.isActive == true) return
    showing = viewModelScope.launch {
      delay(48)
      show(final = false)
    }
  }

  private suspend fun show(final: Boolean) {
    if (final) showing?.cancel()
    val lib = library ?: withContext(Dispatchers.IO) { Library.parse(context.assets.open("openui/library.json").bufferedReader().use { it.readText() }) }.also { library = it }
    val parts = ReplySplit.of(_state.value.text)
    val screen = parts.code?.let { code ->
      val opened = OpenUiSessions.open(lib, session, page = { ask -> openNext(ask) }) { said -> _asks.tryEmit(said) }
      opened.push(code)
      if (final) opened.end()
      session = opened
      OpenUiMapper.screen(opened)
    } ?: OpenUiScreen(null, emptyList())
    // Each piece shows as soon as its statement is written, and one that showed stays while the rest is written.
    val text = _state.value.text
    val grew = text.startsWith(shownText) && shownText.isNotEmpty()
    shownText = text
    _state.update {
      val held = it.held
      if (held != null) {
        val now = whileHeld(held, parts.before, screen, parts.after, screenStarted = parts.code != null)
        it.copy(before = now.before, screen = now.screen, after = now.after, stale = now.stale, progress = if (final) null else streamProgress(parts.code, screen))
      } else {
        val steady = if (grew) steadyScreen(it.screen, screen, final) else screen
        it.copy(before = parts.before, screen = steady, after = parts.after, progress = if (final) null else streamProgress(parts.code, steady))
      }
    }
  }

  /** A tap inside this page on something that carries `@Open`: the next page, opened from this one. */
  private fun openNext(ask: PageAsk) {
    // A glance belongs to no conversation, so it has no pages to open from it.
    if (source != null) return
    val id = _state.value.id ?: return
    if (_state.value.working) return
    _next.tryEmit(GeneratedPage(key.conversation, key.turn, ask.title, ask.what, PagesClient.contextText(ask.context), parent = id, agent = key.agent))
  }
}
