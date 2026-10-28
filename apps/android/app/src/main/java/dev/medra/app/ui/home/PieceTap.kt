package dev.medra.app.ui.home

import androidx.compose.runtime.staticCompositionLocalOf
import dev.medra.app.data.WidgetTap
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Somewhere Medra can be asked to go from a widget or an app's part (`medra.open`, or a tap on a widget). */
sealed interface OpenRequest {
  /**
   * The chat over the screen. [text], when there is some, is said at once (what was typed in the Ask widget, the person's own
   * words for a tap); [app] is the widget's app, which the conversation has in context.
   */
  data class Chat(val text: String = "", val app: String? = null) : OpenRequest

  data class Conversation(val id: String) : OpenRequest

  /** A new conversation with one of the person's agents. */
  data class Agent(val id: String) : OpenRequest

  data class App(val id: String) : OpenRequest

  /** The Medra page left of the home ("Ver todo" of the Conversations and Agents widgets); [section] is the widget's kind. */
  data class MedraPage(val section: PageKind? = null) : OpenRequest
}

/**
 * What `medra.open(what)` asks for, read from what the part sent: `{kind: chat, text?}`, `{kind: conversation, id}`,
 * `{kind: agent, id}`, `{kind: app, id}` or `{kind: medra, section?}` (the Medra page). A chat opened from a part carries [fromApp] for context. Anything else, or one
 * with no id where it needs one, is null and the call is refused.
 */
fun openRequestOf(what: JsonObject?, fromApp: String?, maxText: Int = 2000): OpenRequest? {
  fun text(key: String) = (what?.get(key) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
  val id = text("id").takeIf { dev.medra.app.widgets.validAppId(it) }
  return when (text("kind")) {
    "chat" -> OpenRequest.Chat(text("text").take(maxText), fromApp)
    "conversation" -> id?.let { OpenRequest.Conversation(it) }
    "agent" -> id?.let { OpenRequest.Agent(it) }
    "app" -> id?.let { OpenRequest.App(it) }
    "medra" -> OpenRequest.MedraPage(PageKind.of(text("section")))
    else -> null
  }
}

/**
 * The one rule for what a tap on any of Medra's widgets does, from the widget's [tap] as the server decided it: open its app
 * (a widget with an app behind it; never one [standalone], which has no screen), nothing, the chat over the screen with the
 * app in context, or the person's own words said in that chat (with none, the chat). A kind the phone does not know yet, or
 * a widget whose tap is not known (read before the list came), opens its app when it has one and does nothing otherwise.
 * Null is nothing.
 */
fun pieceTap(tap: WidgetTap?, app: String, standalone: Boolean): OpenRequest? {
  val openApp = if (standalone) null else OpenRequest.App(app)
  return when (tap?.kind) {
    "app" -> openApp
    "nothing" -> null
    "chat" -> OpenRequest.Chat(app = app)
    "said" -> OpenRequest.Chat(tap.said?.trim().orEmpty(), app)
    else -> openApp
  }
}

/**
 * Where a widget on the home, or a part inside an app, sends what it asks to open. Null (a part in a conversation's answer)
 * refuses `medra.open`.
 */
val LocalOpener = staticCompositionLocalOf<((OpenRequest) -> Unit)?> { null }
