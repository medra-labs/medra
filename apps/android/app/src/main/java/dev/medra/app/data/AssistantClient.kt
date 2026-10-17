package dev.medra.app.data

import dev.medra.app.settings.AssistantSettings
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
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
  /** A line saying what the assistant is doing while it works, such as looking at the weather. */
  data class Status(val text: String) : AssistantEvent
  /** The assistant wants to use something that needs the person's yes, and waits for it. */
  data class Ask(val id: String, val title: String, val detail: String) : AssistantEvent
  data class Done(val text: String) : AssistantEvent
  /** [message] is the backend's own, or null when the assistant could not be reached or did not answer. */
  data class Failed(val message: String?) : AssistantEvent
}

data class Turn(val role: String, val content: String)

/** What the header of a conversation shows of an agent. */
data class AgentFace(val id: String, val name: String, val icon: String, val role: String)

/** Asks the backend and gives back its server-sent events as they arrive. */
class AssistantClient(private val settings: AssistantSettings = AssistantSettings()) {
  /** [edit] says the person acted on a screen, and the assistant should answer with a patch of it. */
  fun chat(message: String, history: List<Turn>, edit: Boolean = false): Flow<AssistantEvent> =
    flow {
      val body = JsonObject(
        mapOf(
          "message" to JsonPrimitive(message),
          "agent" to JsonPrimitive(settings.agent),
          "edit" to JsonPrimitive(edit),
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
          emit(AssistantEvent.Failed(null))
          return@flow
        }
        connection.inputStream.bufferedReader().useLines { lines ->
          for (line in lines) event(line)?.let { emit(it) }
        }
      } catch (e: java.io.IOException) {
        emit(AssistantEvent.Failed(null))
      } finally {
        connection.disconnect()
      }
    }.flowOn(Dispatchers.IO)

  /** The person's answer to an [AssistantEvent.Ask]. */
  suspend fun answer(id: String, allow: Boolean) {
    withContext(Dispatchers.IO) {
      try {
        val connection = (URL("${settings.baseUrl}/approve").openConnection() as HttpURLConnection).apply {
          requestMethod = "POST"
          doOutput = true
          setRequestProperty("content-type", "application/json")
          connectTimeout = 10_000
          readTimeout = 10_000
        }
        try {
          connection.outputStream.use { it.write(JsonObject(mapOf("id" to JsonPrimitive(id), "allow" to JsonPrimitive(allow))).toString().toByteArray()) }
          connection.responseCode
        } finally {
          connection.disconnect()
        }
      } catch (e: java.io.IOException) {
        // The turn waiting for the answer times out and counts it as a no.
      }
    }
  }

  /** The agent's name, icon and role, for the header. Null when the assistant cannot be reached. */
  suspend fun agent(): AgentFace? =
    withContext(Dispatchers.IO) {
      try {
        val connection = (URL("${settings.baseUrl}/agents/${settings.agent}").openConnection() as HttpURLConnection).apply { connectTimeout = 10_000; readTimeout = 10_000 }
        try {
          if (connection.responseCode != 200) return@withContext null
          val o = Json.parseToJsonElement(connection.inputStream.bufferedReader().use { it.readText() }).jsonObject
          AgentFace(o.getValue("id").jsonPrimitive.content, o.getValue("name").jsonPrimitive.content, o.getValue("icon").jsonPrimitive.content, o.getValue("role").jsonPrimitive.content)
        } finally {
          connection.disconnect()
        }
      } catch (e: java.io.IOException) {
        null
      }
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
        "ask" -> Json.parseToJsonElement(text).jsonObject.let { AssistantEvent.Ask(it.getValue("id").jsonPrimitive.content, it.getValue("title").jsonPrimitive.content, it.getValue("detail").jsonPrimitive.content) }
        "done" -> AssistantEvent.Done(text)
        "error" -> AssistantEvent.Failed(text)
        else -> null
      }
    }
  }
}
