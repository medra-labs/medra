package dev.medra.app.data

import dev.openui.lang.Library
import dev.openui.lang.Runtime
import dev.openui.lang.Session
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** How a screen's session is opened, and what its buttons say to the assistant. */
object OpenUiSessions {
  /**
   * A session for a screen text that was just read again. It keeps the person's values from [previous], the session
   * the same screen had before, so a tick or a pick survives the next chunk of the stream and the model's next patch.
   * [send] receives what a button asked the assistant, with the context it carries.
   */
  fun open(library: Library, previous: Session?, send: (String) -> Unit): Session =
    Session(library, previous?.runtime ?: Runtime(), onEvent = { if (it.type == "continue_conversation") send(say(it.humanFriendlyMessage, it.params?.get("context"))) })

  /** The button's words, then its context as JSON when it has one: `Context: ["Passport","Charger"]`. */
  fun say(message: String, context: Any?): String =
    if (context == null) message else message + "\n\nContext: " + Json.encodeToString(JsonElement.serializer(), OpenUiMapper.value(context))
}
