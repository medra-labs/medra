package dev.medra.app.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** What the server's pairing QR holds: `medra://pair?url=<address>&code=<code>`. */
data class PairInvite(val url: String, val code: String)

/** What came of trying to pair. */
sealed interface PairResult {
  data class Paired(val server: Server) : PairResult
  /** The address is not one the app can call. */
  data object BadAddress : PairResult
  /** The server answered and did not take the code: wrong, used or expired. */
  data object WrongCode : PairResult
  /** Nothing answered at that address. */
  data object NoAnswer : PairResult
}

object Pairing {
  /** The invite in a pairing link, or null when it is not one. The address is cleaned as if it were typed. */
  fun invite(link: String?): PairInvite? {
    val uri = runCatching { URI(link?.trim() ?: return null) }.getOrNull() ?: return null
    if (uri.scheme != "medra" || uri.host != "pair") return null
    val query = uri.rawQuery?.split('&').orEmpty().mapNotNull { part ->
      val (k, v) = part.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
      runCatching { URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8") }.getOrNull()
    }.toMap()
    val url = query["url"]?.let(::cleanAddress) ?: return null
    return PairInvite(url, query["code"].orEmpty().trim())
  }

  /** The body `POST /pair` takes. */
  fun body(code: String, deviceName: String): String =
    JsonObject(mapOf("code" to JsonPrimitive(code.trim()), "device_name" to JsonPrimitive(deviceName))).toString()

  /** The token in the answer of `POST /pair`, or null. */
  fun token(body: String): String? =
    runCatching { (Json.parseToJsonElement(body).jsonObject["token"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } }.getOrNull()

  /** Sends the code to the server at [address] and, when it takes it, gives back the server with this device's token. */
  suspend fun pair(address: String, code: String, deviceName: String, path: String = "/pair", timeoutMillis: Int = 10_000): PairResult {
    val url = cleanAddress(address) ?: return PairResult.BadAddress
    return withContext(Dispatchers.IO) {
      try {
        val connection = (URL("$url$path").openConnection() as HttpURLConnection).apply {
          requestMethod = "POST"
          doOutput = true
          connectTimeout = timeoutMillis
          readTimeout = timeoutMillis
          setRequestProperty("content-type", "application/json")
        }
        try {
          connection.outputStream.use { it.write(body(code, deviceName).toByteArray()) }
          val status = connection.responseCode
          val text = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
          val token = if (status == 200) token(text) else null
          if (token != null) PairResult.Paired(Server(url, token)) else PairResult.WrongCode
        } finally {
          connection.disconnect()
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: IOException) {
        PairResult.NoAnswer
      } catch (e: IllegalArgumentException) {
        PairResult.BadAddress
      }
    }
  }
}
