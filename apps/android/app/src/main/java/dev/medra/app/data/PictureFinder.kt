package dev.medra.app.data

import dev.medra.app.settings.AssistantSettings
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What the backend answered to `GET /image`. A miss is an answer; a failure is not, and is asked again next time. */
sealed interface Lookup {
  data class Found(val imageUrl: String, val thumbnailUrl: String?, val sourceUrl: String?) : Lookup
  data object Missing : Lookup
  data object Failed : Lookup
}

/** Asks the assistant's backend for the picture a screen named with `find` (services/README.md). */
class PictureLookupClient(private val settings: AssistantSettings = AssistantSettings()) {
  suspend fun lookup(query: String, ratio: String?): Lookup =
    withContext(Dispatchers.IO) {
      try {
        val url = "${settings.baseUrl()}/image?q=${URLEncoder.encode(query, "UTF-8")}" + (ratio?.let { "&ratio=${URLEncoder.encode(it, "UTF-8")}" } ?: "")
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
          connectTimeout = 10_000
          readTimeout = 20_000
        }
        try {
          val code = connection.responseCode
          parse(code, if (code in 200..299) connection.inputStream.bufferedReader().use { it.readText() } else "")
        } finally {
          connection.disconnect()
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Lookup.Failed
      }
    }

  companion object {
    /** 200 with a link is found, 404 is a miss, and anything else (a limit, a failing search, a bad body) is a failure. */
    fun parse(code: Int, body: String): Lookup =
      when (code) {
        404 -> Lookup.Missing
        200 -> runCatching {
          val o = Json.parseToJsonElement(body).jsonObject
          Lookup.Found(
            imageUrl = o.getValue("image_url").jsonPrimitive.content,
            thumbnailUrl = o["thumbnail_url"]?.jsonPrimitive?.contentOrNull,
            sourceUrl = o["source_url"]?.jsonPrimitive?.contentOrNull,
          )
        }.getOrDefault(Lookup.Failed)
        else -> Lookup.Failed
      }
  }
}

/**
 * The pictures found so far in this session, so a screen that is drawn again does not ask again. Finds and misses are
 * remembered; a failure is not. It never throws: anything that goes wrong is a picture that is not there.
 */
class PictureFinder(private val lookup: suspend (query: String, ratio: String?) -> Lookup) {
  private val memory = HashMap<String, Lookup>()
  private val slots = Semaphore(MAX_AT_ONCE)

  /** What is already known for [find], or null when it was not asked yet. */
  fun cached(find: String?, ratio: String? = null): Lookup? = key(find, ratio)?.let { synchronized(memory) { memory[it] } }

  suspend fun find(find: String?, ratio: String? = null): Lookup {
    val query = clean(find) ?: return Lookup.Missing
    val key = key(find, ratio)!!
    cached(find, ratio)?.let { return it }
    return try {
      // A few at a time keeps a long carousel from asking for everything at once.
      slots.withPermit {
        cached(find, ratio) ?: lookup(query, ratio).also { if (it !is Lookup.Failed) synchronized(memory) { memory[key] = it } }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Lookup.Failed
    }
  }

  private fun clean(find: String?): String? = find?.replace(Regex("\\s+"), " ")?.trim()?.take(MAX_QUERY)?.takeIf { it.length >= 2 }

  private fun key(find: String?, ratio: String?): String? = clean(find)?.let { "${it.lowercase()}|${ratio.orEmpty()}" }

  companion object {
    /** The backend cuts a longer `find` anyway (`image_find_max_query_chars`); the client does not send more. */
    const val MAX_QUERY = 120
    const val MAX_AT_ONCE = 3
  }
}
