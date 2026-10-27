package dev.medra.app.data

import dev.medra.app.settings.AssistantSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What the server says while it writes a page opened by a tap (services/README.md, "Pages"). */
sealed interface PageEvent {
  /** The page's id, its title, and whether it came whole from what the server kept. */
  data class Opened(val id: String, val title: String, val cached: Boolean) : PageEvent
  data class Delta(val text: String) : PageEvent
  /** The text so far is discarded: a corrected one, or the one after a tool, follows. */
  data class Retry(val cause: RetryCause = RetryCause.Unknown) : PageEvent
  data class Status(val text: String) : PageEvent
  data class Done(val text: String) : PageEvent
  /** [message] is the server's words, or null when it could not be reached. */
  data class Failed(val message: String?) : PageEvent
}

/** Where a page is tapped: the conversation, the answer (as the log counts its turns) and the page it was tapped in, if any. */
data class PagePlace(val conversation: String, val turn: Int, val parent: String? = null)

/** Opens pages and reads them again, as server-sent events. */
class PagesClient(private val connection: Connection = Connection.shared(), private val settings: AssistantSettings = AssistantSettings()) {
  /** Opens the page [ask] asks for at [place]: the kept one at once when the same tap made it before, or one written now. */
  fun open(place: PagePlace, ask: PageAsk, agent: String): Flow<PageEvent> {
    val body = JsonObject(
      buildMap {
        put("turn", JsonPrimitive(place.turn))
        place.parent?.let { put("parent", JsonPrimitive(it)) }
        put("title", JsonPrimitive(ask.title))
        put("what", JsonPrimitive(ask.what))
        put("context", ask.context ?: JsonNull)
        put("agent", JsonPrimitive(agent))
        put("locale", JsonPrimitive(java.util.Locale.getDefault().toLanguageTag()))
      },
    ).toString()
    return stream(AssistantClient.conversationPath(place.conversation, "/pages"), "POST", body)
  }

  /**
   * A glance at [text] selected or tapped in Medra, read in its [context], or with [more] the fuller answer
   * (services/src/medra/explain.py). It comes in the same events as a page.
   */
  fun explain(text: String, context: String?, more: Boolean = false): Flow<PageEvent> {
    val body = JsonObject(
      buildMap {
        put("text", JsonPrimitive(text))
        context?.let { put("context", JsonPrimitive(it)) }
        put("depth", JsonPrimitive(if (more) "more" else "glance"))
        put("locale", JsonPrimitive(java.util.Locale.getDefault().toLanguageTag()))
      },
    ).toString()
    return stream("/explain", "POST", body)
  }

  /** A page as the server keeps it, or as it is being written. */
  fun read(conversation: String, page: String): Flow<PageEvent> = stream(AssistantClient.conversationPath(conversation, "/pages/$page"), "GET", null)

  private fun stream(path: String?, method: String, body: String?): Flow<PageEvent> =
    flow {
      if (path == null) {
        emit(PageEvent.Failed(null))
        return@flow
      }
      val call = connection.open(path, method, readTimeoutMillis = settings.chatReadTimeoutMillis)
      if (call == null) {
        emit(PageEvent.Failed(null))
        return@flow
      }
      call.setRequestProperty("accept", "text/event-stream")
      try {
        if (body != null) {
          call.doOutput = true
          call.setRequestProperty("content-type", "application/json")
          call.outputStream.use { it.write(body.toByteArray()) }
        }
        currentCoroutineContext()[Job]?.invokeOnCompletion { call.disconnect() }
        val code = connection.status(call)
        if (code != 200) {
          emit(PageEvent.Failed(null))
          return@flow
        }
        call.inputStream.bufferedReader().useLines { lines -> for (line in lines) event(line)?.let { emit(it) } }
      } catch (e: java.io.IOException) {
        connection.failed()
        emit(PageEvent.Failed(null))
      } finally {
        call.disconnect()
      }
    }.flowOn(Dispatchers.IO)

  companion object {
    /** One line of the stream: a `data:` line holds an event; anything else, or an event this phone does not know, is null. */
    fun event(line: String): PageEvent? {
      if (!line.startsWith("data: ")) return null
      val o = runCatching { Json.parseToJsonElement(line.removePrefix("data: ")).jsonObject }.getOrNull() ?: return null
      val text = o["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
      return when (o["type"]?.jsonPrimitive?.contentOrNull) {
        "page" -> runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.let { d ->
          val id = d["id"]?.jsonPrimitive?.contentOrNull ?: return null
          PageEvent.Opened(id, d["title"]?.jsonPrimitive?.contentOrNull.orEmpty(), d["cached"]?.jsonPrimitive?.booleanOrNull ?: false)
        }
        "delta" -> PageEvent.Delta(text)
        "retry" -> PageEvent.Retry(RetryCause.of(text))
        "status" -> PageEvent.Status(text)
        "done" -> PageEvent.Done(text)
        "error" -> PageEvent.Failed(text)
        else -> null
      }
    }

    /** The context an `@Open` carries, as JSON text for a navigation key, and back. */
    fun contextText(context: JsonElement?): String? = context?.toString()

    fun contextOf(text: String?): JsonElement? = text?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
  }
}
