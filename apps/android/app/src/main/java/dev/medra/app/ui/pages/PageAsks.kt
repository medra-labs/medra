package dev.medra.app.ui.pages

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** What a tap inside a page asks the agent, for the conversation the page opened over: its id and the words. */
data class PageAsked(val conversation: String, val text: String)

/**
 * Carries a tap inside a page that asks the agent back to its conversation, which sends it as the next message once the
 * pages above it are closed. Kept for a moment, so the conversation gets it as it comes back on screen.
 */
object PageAsks {
  private val flow = MutableSharedFlow<PageAsked>(replay = 1, extraBufferCapacity = 2)
  val asked: SharedFlow<PageAsked> = flow

  fun ask(conversation: String, text: String) {
    flow.tryEmit(PageAsked(conversation, text))
  }

  /** Forgets what was asked once the conversation sent it, so coming back later does not send it again. */
  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  fun taken() = flow.resetReplayCache()
}
