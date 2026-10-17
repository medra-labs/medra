package dev.medra.app.data

import dev.medra.app.settings.AssistantSettings
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What the backend says while it writes a screen (services/README.md). */
sealed interface AssistantEvent {
  data class Delta(val text: String) : AssistantEvent
  /** The screen so far is discarded, and a corrected one follows. */
  data object Retry : AssistantEvent
  data class Done(val text: String) : AssistantEvent
  data class Failed(val message: String) : AssistantEvent
}

data class Turn(val role: String, val content: String)

/** Asks the backend and gives back its server-sent events as they arrive. */
class AssistantClient(private val settings: AssistantSettings = AssistantSettings()) {
  fun chat(message: String, history: List<Turn>): Flow<AssistantEvent> =
    flow {
      val body = JsonObject(
        mapOf(
          "message" to JsonPrimitive(message),
          "agent" to JsonPrimitive(settings.agent),
          // The phone's language only breaks a tie: the assistant follows the language of each message.
          "locale" to JsonPrimitive(java.util.Locale.getDefault().toLanguageTag()),
          "history" to JsonArray(history.map { JsonObject(mapOf("role" to JsonPrimitive(it.role), "content" to JsonPrimitive(it.content))) }),
        ),
      ).toString()
      val connection = (URL("${settings.baseUrl}/chat").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        doOutput = true
        setRequestProperty("content-type", "application/json")
        setRequestProperty("accept", "text/event-stream")
        connectTimeout = 10_000
        readTimeout = 120_000
      }
      try {
        connection.outputStream.use { it.write(body.toByteArray()) }
        if (connection.responseCode != 200) {
          emit(AssistantEvent.Failed("The assistant answered ${connection.responseCode}"))
          return@flow
        }
        connection.inputStream.bufferedReader().useLines { lines ->
          for (line in lines) event(line)?.let { emit(it) }
        }
      } catch (e: java.io.IOException) {
        emit(AssistantEvent.Failed(e.message ?: "The assistant could not be reached"))
      } finally {
        connection.disconnect()
      }
    }.flowOn(Dispatchers.IO)

  companion object {
    /** One line of the stream: a `data:` line holds an event, anything else is a blank separator. */
    fun event(line: String): AssistantEvent? {
      if (!line.startsWith("data: ")) return null
      val o = Json.parseToJsonElement(line.removePrefix("data: ")).jsonObject
      val text = o["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
      return when (o["type"]?.jsonPrimitive?.content) {
        "delta" -> AssistantEvent.Delta(text)
        "retry" -> AssistantEvent.Retry
        "done" -> AssistantEvent.Done(text)
        "error" -> AssistantEvent.Failed(text)
        else -> null
      }
    }
  }
}
