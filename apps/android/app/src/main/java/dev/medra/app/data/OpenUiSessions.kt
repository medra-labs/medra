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
   * the same screen had before, so a tick or a pick survives the next chunk of the stream.
   * [send] receives what a button asked the assistant, with the context it carries. A button whose context names an app
   * and an entry (`{app, entry}`, services/README.md) logs that entry: it goes to [app] instead of the model when given.
   * [fresh] starts the values again, as after an entry was logged and the field should be empty.
   */
  fun open(library: Library, previous: Session?, fresh: Boolean = false, app: ((AppEntryCall) -> Unit)? = null, send: (String) -> Unit): Session =
    Session(library, previous?.runtime?.takeUnless { fresh } ?: Runtime(), onEvent = { event ->
      if (event.type == "continue_conversation") {
        val context = event.params?.get("context")
        val call = if (app != null && context != null) MedraAppsClient.route(OpenUiMapper.value(context)) else null
        if (call != null) app?.invoke(call) else send(say(event.humanFriendlyMessage, context))
      }
    })

  /** What comes between a tap's words and its context, so a bubble can show only the words. */
  const val CONTEXT = "\n\nContext: "

  /** The button's words, then its context as JSON when it has one: `Context: ["Passport","Charger"]`. */
  fun say(message: String, context: Any?): String =
    if (context == null) message else message + CONTEXT + Json.encodeToString(JsonElement.serializer(), OpenUiMapper.value(context))
}
