package dev.medra.app.data

import dev.medra.app.settings.AssistantSettings
import dev.medra.app.settings.DayCardSettings
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The card the assistant prepared for a day: a screen in OpenUI Lang, as `GET /proactive/today` sends it (services/README.md). */
data class DayCard(
  /** The day it is for, `YYYY-MM-DD`. */
  val date: String,
  val screen: String,
  /** When it was prepared; a new card for the same day has a different one. */
  val createdAt: String,
)

/** What asking for the card came to. */
sealed interface DayCardResult {
  data class Card(val card: DayCard) : DayCardResult
  /** The backend has none for the person: it is turned off (404) or it sent something that is not a card. */
  data object Missing : DayCardResult
  /** The backend could not be reached or failed. */
  data object Unavailable : DayCardResult
  /** A new card was asked for too soon after the last one (429). */
  data object TooSoon : DayCardResult
}

/** Where the card comes from, so the logic around it can be tested without a network. */
interface DayCardSource {
  /** Today's card; the backend prepares it the first time it is asked. */
  suspend fun today(): DayCardResult

  /** A new card for today, replacing the kept one only when it succeeds. */
  suspend fun refresh(): DayCardResult
}

class DayCardClient(private val settings: AssistantSettings = AssistantSettings(), private val card: DayCardSettings = DayCardSettings()) : DayCardSource {
  override suspend fun today() = call("GET", "/proactive/today")

  override suspend fun refresh() = call("POST", "/proactive/refresh")

  private suspend fun call(method: String, path: String): DayCardResult =
    withContext(Dispatchers.IO) {
      try {
        val connection = (URL("${settings.baseUrl()}$path").openConnection() as HttpURLConnection).apply {
          requestMethod = method
          connectTimeout = 5_000
          readTimeout = card.loadTimeoutSeconds * 1000
          if (method == "POST") {
            doOutput = true
            setRequestProperty("content-type", "application/json")
          }
        }
        try {
          if (method == "POST") connection.outputStream.use { it.write("{}".toByteArray()) }
          val code = connection.responseCode
          val body = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
          result(code, body)
        } finally {
          connection.disconnect()
        }
      } catch (e: java.io.IOException) {
        DayCardResult.Unavailable
      }
    }

  companion object {
    /** What a response means. */
    fun result(code: Int, body: String): DayCardResult =
      when {
        code in 200..299 -> card(body)?.let { DayCardResult.Card(it) } ?: DayCardResult.Missing
        code == 404 -> DayCardResult.Missing
        code == 429 -> DayCardResult.TooSoon
        else -> DayCardResult.Unavailable
      }

    /** The card in a response body, or null when it is not one (no screen, or not JSON). */
    fun card(body: String): DayCard? =
      runCatching {
        val o = Json.parseToJsonElement(body).jsonObject
        val screen = o["screen"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        DayCard(o["date"]?.jsonPrimitive?.contentOrNull.orEmpty(), screen, o["created_at"]?.jsonPrimitive?.contentOrNull.orEmpty())
      }.getOrNull()
  }
}
