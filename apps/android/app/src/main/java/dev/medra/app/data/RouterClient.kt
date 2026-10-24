package dev.medra.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLEncoder

/** An agent a routed wake could have gone to instead. */
@Serializable
data class OtherAgent(val id: String, val name: String = "", val icon: String? = null)

/** A correction already made on a wake: where the person sent it ([to], null for "not for this agent") and whether the router now agrees. */
@Serializable
data class Corrected(val to: String? = null, val at: String = "", val fixed: Boolean = false)

/** What a wake the router caused offers (services/src/medra/wake/api.py, `correctable`): the other agents, and the correction made. */
@Serializable
data class WakeCorrect(val others: List<OtherAgent> = emptyList(), val done: Corrected? = null)

/** What corrections left for an agent: a text it should get ([positive]) or should not. */
@Serializable
data class RouterExample(val id: String, val text: String, val positive: Boolean = false, val at: String = "")

/** A keyword learned from a correction, with its [weight] now (it fades while unused). */
@Serializable
data class RouterKeyword(val word: String, val weight: Double = 0.0)

/** The examples and keywords set by hand in the server's settings (`router.agents`), shown but not deleted here. */
@Serializable
data class RouterSet(val examples: List<String> = emptyList(), val keywords: List<String> = emptyList())

/** What the router knows of one agent besides its description (`GET /router/agents/{id}`). */
@Serializable
data class RouterView(
  val agent: String = "",
  val examples: List<RouterExample> = emptyList(),
  val keywords: List<RouterKeyword> = emptyList(),
  val set: RouterSet = RouterSet(),
) {
  val isEmpty: Boolean get() = examples.isEmpty() && keywords.isEmpty() && set.examples.isEmpty() && set.keywords.isEmpty()
}

/** The router's answer to a correction, read back: whether the same notification would now go where the person said. */
@Serializable
data class CorrectionResult(val ok: Boolean = false, val fixed: Boolean = false)

/** Corrects what the router sent and reads and deletes what corrections taught it (services/src/medra/wake/corrections.py). */
class RouterClient(private val connection: Connection = Connection.shared()) {
  /** "Not for this agent" ([to] null) or "send it to [to]" on [wake]. Null when the server did not take it. */
  suspend fun correct(wake: String, to: String?): CorrectionResult? =
    connection.request("POST", "/router/corrections", correctionBody(wake, to))?.takeIf { it.code == 200 }
      ?.let { runCatching { json.decodeFromString<CorrectionResult>(it.body) }.getOrNull() }

  suspend fun view(agent: String): RouterView? = read(connection.request("GET", "/router/agents/$agent"))

  /** Deletes an example; the view as it is now, or null when the server did not take it. */
  suspend fun forgetExample(agent: String, id: String): RouterView? = read(connection.request("DELETE", "/router/agents/$agent/examples/$id"))

  suspend fun forgetKeyword(agent: String, word: String): RouterView? =
    read(connection.request("DELETE", "/router/agents/$agent/keywords/${URLEncoder.encode(word, "UTF-8").replace("+", "%20")}"))

  private fun read(reply: Reply?): RouterView? = reply?.takeIf { it.code == 200 }?.let { runCatching { json.decodeFromString<RouterView>(it.body) }.getOrNull() }

  companion object {
    val json = RoutinesClient.json

    fun correctionBody(wake: String, to: String?): String =
      JsonObject(buildMap {
        put("wake", JsonPrimitive(wake))
        to?.let { put("to", JsonPrimitive(it)) }
      }).toString()
  }
}
