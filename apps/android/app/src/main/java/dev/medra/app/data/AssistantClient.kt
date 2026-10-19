package dev.medra.app.data

import dev.medra.app.settings.AssistantSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What the backend says while it writes a screen (services/README.md). */
sealed interface AssistantEvent {
  data class Delta(val text: String) : AssistantEvent
  /** The screen so far is discarded, and a corrected one follows. */
  data object Retry : AssistantEvent
  /** A line saying what the assistant is doing while it works, such as looking at the weather. */
  data class Status(val text: String) : AssistantEvent
  /**
   * The assistant wants to use something that needs the person's yes, and waits for it. [effect] (read, write or external)
   * and [undoable] say what the call does to the world when the backend tells; a question that does not say asks once.
   */
  data class Ask(val id: String, val title: String, val detail: String, val effect: String? = null, val undoable: Boolean? = null) : AssistantEvent
  /** The agent offers something at the end of its answer, just before [Done]: today an app made from a template. */
  data class Offer(val offer: AppOffer) : AssistantEvent
  /** An app was made ([changed] false) or changed by a tool in this turn, as soon as it was: the conversation shows its card. */
  data class App(val app: MedraApp, val changed: Boolean = false) : AssistantEvent
  data class Done(val text: String) : AssistantEvent
  /** [message] is the backend's own, or null when the assistant could not be reached or did not answer. */
  data class Failed(val message: String?) : AssistantEvent
  /** The agent cannot answer: it is paused (409) or it is no longer the person's (404). */
  data class Unavailable(val paused: Boolean) : AssistantEvent
}

data class Turn(val role: String, val content: String)

/** Asks the backend and gives back its server-sent events as they arrive. */
class AssistantClient(private val connection: Connection = Connection.shared(), private val settings: AssistantSettings = AssistantSettings()) {
  /** [edit] says the person acted on a screen, and the assistant should answer with a patch of it. */
  fun chat(message: String, history: List<Turn>, edit: Boolean = false, agent: String = settings.agent): Flow<AssistantEvent> =
    flow {
      val body = JsonObject(
        mapOf(
          "message" to JsonPrimitive(message),
          "agent" to JsonPrimitive(agent),
          "edit" to JsonPrimitive(edit),
          // The phone's language only breaks a tie: the assistant follows the language of each message.
          "locale" to JsonPrimitive(java.util.Locale.getDefault().toLanguageTag()),
          "history" to JsonArray(history.map { JsonObject(mapOf("role" to JsonPrimitive(it.role), "content" to JsonPrimitive(it.content))) }),
        ),
      ).toString()
      val call = connection.open("/chat", "POST", readTimeoutMillis = settings.chatReadTimeoutMillis)
      if (call == null) {
        emit(AssistantEvent.Failed(null))
        return@flow
      }
      call.doOutput = true
      call.setRequestProperty("content-type", "application/json")
      call.setRequestProperty("accept", "text/event-stream")
      try {
        call.outputStream.use { it.write(body.toByteArray()) }
        // Stopping the answer closes the connection, which ends the read that waits for the next line.
        currentCoroutineContext()[Job]?.invokeOnCompletion { call.disconnect() }
        val code = connection.status(call)
        if (code != 200) {
          emit(if (code == 409 || code == 404) AssistantEvent.Unavailable(paused = code == 409) else AssistantEvent.Failed(null))
          return@flow
        }
        call.inputStream.bufferedReader().useLines { lines ->
          for (line in lines) event(line)?.let { emit(it) }
        }
      } catch (e: java.io.IOException) {
        connection.failed()
        emit(AssistantEvent.Failed(null))
      } finally {
        call.disconnect()
      }
    }.flowOn(Dispatchers.IO)

  /** The person's answer to an [AssistantEvent.Ask]. */
  suspend fun answer(id: String, allow: Boolean) {
    // When it does not arrive, the turn waiting for the answer times out and counts it as a no.
    connection.request("POST", "/approve", JsonObject(mapOf("id" to JsonPrimitive(id), "allow" to JsonPrimitive(allow))).toString())
  }

  companion object {
    /** One line of the stream: a `data:` line holds an event, anything else is a blank separator. */
    fun event(line: String): AssistantEvent? {
      if (!line.startsWith("data: ")) return null
      val o = Json.parseToJsonElement(line.removePrefix("data: ")).jsonObject
      val text = o["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
      return when (o["type"]?.jsonPrimitive?.content) {
        "delta" -> AssistantEvent.Delta(text)
        "retry" -> AssistantEvent.Retry
        "status" -> AssistantEvent.Status(text)
        "ask" -> Json.parseToJsonElement(text).jsonObject.let { AssistantEvent.Ask(it.getValue("id").jsonPrimitive.content, it.getValue("title").jsonPrimitive.content, it.getValue("detail").jsonPrimitive.content, it["effect"]?.jsonPrimitive?.contentOrNull, it["undoable"]?.jsonPrimitive?.booleanOrNull) }
        "offer" -> MedraAppsClient.offer(text)?.let { AssistantEvent.Offer(it) }
        "app" -> runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.takeIf { it["id"] != null }?.let { AssistantEvent.App(MedraAppsClient.app(it), changed = it["action"]?.jsonPrimitive?.contentOrNull == "changed") }
        "done" -> AssistantEvent.Done(text)
        "error" -> AssistantEvent.Failed(text)
        else -> null
      }
    }
  }
}
