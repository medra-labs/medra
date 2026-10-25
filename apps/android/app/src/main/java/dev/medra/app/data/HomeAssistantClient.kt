package dev.medra.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * The person's Home Assistant as their server holds it (`GET /home-assistant`, services/src/medra/home_assistant.py):
 * whether it is connected, where, whether that is on the home network and whether its token is kept. The token itself
 * never comes back; [tokenKept] only says the server has one.
 */
data class HomeAssistantState(
  val connected: Boolean,
  val url: String? = null,
  val private: Boolean = false,
  val tokenKept: Boolean = false,
  /** What Home Assistant said about itself when it was connected: its name ("Casa") and version. */
  val name: String? = null,
  val version: String? = null,
)

/** What came of connecting or disconnecting: the state the server holds now, or why not, in the server's words. */
sealed interface HomeAssistantAnswer {
  data class Done(val state: HomeAssistantState) : HomeAssistantAnswer

  /** The server refused it: [reason] is its code (`refused`, `unreachable`, `missing`...), [message] its words. */
  data class Refused(val reason: String, val message: String) : HomeAssistantAnswer

  /** The server could not be reached. */
  data object Unreached : HomeAssistantAnswer
}

/** Reads, connects and disconnects the person's Home Assistant. The token goes in the body of one POST and nowhere else. */
class HomeAssistantClient(private val connection: Connection = Connection.shared(), private val path: String = PATH) {
  /** The state now; null when the server cannot be reached or does not know Home Assistant. */
  suspend fun state(): HomeAssistantState? = connection.request("GET", path)?.takeIf { it.code == 200 }?.let { runCatching { parseState(it.body) }.getOrNull() }

  suspend fun connect(url: String, token: String?): HomeAssistantAnswer = answer(connection.request("POST", path, connectBody(url, token), readTimeoutMillis = 30_000))

  suspend fun disconnect(): HomeAssistantAnswer = answer(connection.request("DELETE", path))

  companion object {
    const val PATH = "/home-assistant"

    /** The body `POST /home-assistant` takes. A blank [token] is left out, so the server keeps the one it has for that address. */
    fun connectBody(url: String, token: String?): String =
      JsonObject(buildMap {
        put("url", JsonPrimitive(url.trim()))
        token?.trim()?.takeIf { it.isNotEmpty() }?.let { put("token", JsonPrimitive(it)) }
      }).toString()

    fun parseState(text: String): HomeAssistantState {
      val o = Json.parseToJsonElement(text).jsonObject
      fun s(obj: JsonObject?, k: String) = (obj?.get(k) as? JsonPrimitive)?.contentOrNull
      fun b(k: String) = (o[k] as? JsonPrimitive)?.booleanOrNull == true
      val home = o["home"] as? JsonObject
      return HomeAssistantState(b("connected"), s(o, "url"), b("private"), b("token"), s(home, "location_name"), s(home, "version"))
    }

    /** What a reply says: the new state, the server's reason (FastAPI puts it under `detail`), or that nothing came back. */
    fun answer(reply: Reply?): HomeAssistantAnswer {
      reply ?: return HomeAssistantAnswer.Unreached
      if (reply.code == 200) return runCatching { HomeAssistantAnswer.Done(parseState(reply.body)) }.getOrElse { HomeAssistantAnswer.Refused("invalid", "") }
      val detail = runCatching { Json.parseToJsonElement(reply.body).jsonObject["detail"] }.getOrNull()
      val o = detail as? JsonObject
      val reason = (o?.get("reason") as? JsonPrimitive)?.contentOrNull ?: "failed"
      val message = (o?.get("message") as? JsonPrimitive)?.contentOrNull ?: (detail as? JsonPrimitive)?.contentOrNull.orEmpty()
      return HomeAssistantAnswer.Refused(reason, message)
    }
  }
}
