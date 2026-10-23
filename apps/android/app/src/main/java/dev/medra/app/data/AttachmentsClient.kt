package dev.medra.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.io.InputStream
import java.net.URLEncoder

/**
 * A file attached to a conversation, as the server tells the phone of it (services/README.md, Attachments): never its
 * text. [readable] is false when it could not be read (a scanned PDF, a damaged file), and [note] then says why in the
 * person's language; a note on a readable file says it was cut.
 */
data class ChatFile(
  val id: String,
  val name: String,
  /** Its kind as the server names it: pdf, docx, pptx, xlsx, txt, md or csv. */
  val type: String,
  val size: Long,
  val readable: Boolean = true,
  val note: String? = null,
  /** The turn it came before: the message it was sent with, or the next one while it waits in the bar. */
  val at: Int = 0,
  /** Taken out of the conversation: the agent no longer reads it. */
  val removed: Boolean = false,
) {
  companion object {
    /** The server's description of a file (the `attachment` event, or an upload's answer); null when it is not one. */
    fun of(o: JsonObject?): ChatFile? {
      o ?: return null
      fun t(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
      val id = t("id")?.takeIf { it.isNotBlank() } ?: return null
      return ChatFile(
        id = id,
        name = t("name").orEmpty().ifBlank { id },
        type = t("type").orEmpty(),
        size = (o["size"] as? JsonPrimitive)?.longOrNull ?: 0,
        readable = (o["readable"] as? JsonPrimitive)?.booleanOrNull ?: true,
        note = t("note")?.takeIf { it.isNotBlank() },
      )
    }
  }
}

/** What sending a file came to: kept (with the conversation it went to), refused with the server's words, or not reached. */
sealed interface AttachOutcome {
  data class Kept(val file: ChatFile, val conversation: String) : AttachOutcome
  /** The server said no (413 too big, 415 a kind it does not read, 409 too many), in the person's language. */
  data class Refused(val code: Int, val message: String?) : AttachOutcome
  data object Unreachable : AttachOutcome
}

/** Sends files to a conversation and takes them out (POST/DELETE .../attachments). */
class AttachmentsClient(private val connection: Connection = Connection.shared(), private val readTimeoutMillis: Int = 120_000) {
  /**
   * Sends [body] as [name] to [conversation], or to a new conversation the server names when it is null. [lang] is the
   * language the server says its reasons in. [progress] hears the share sent, from 0 to 1, or null while the size is not
   * known.
   */
  suspend fun attach(
    conversation: String?,
    name: String,
    mime: String?,
    size: Long?,
    body: InputStream,
    lang: String,
    incognito: Boolean,
    progress: (Float?) -> Unit = {},
  ): AttachOutcome = withContext(Dispatchers.IO) {
    val path = (if (conversation == null) "/attachments" else "/conversations/$conversation/attachments") + "?lang=" + URLEncoder.encode(lang, "UTF-8")
    val call = connection.open(path, "POST", readTimeoutMillis) ?: return@withContext AttachOutcome.Unreachable
    val boundary = "medra" + System.nanoTime().toString(16)
    val head = buildString {
      append("--$boundary\r\n")
      append("Content-Disposition: form-data; name=\"incognito\"\r\n\r\n")
      append(if (incognito) "true" else "false").append("\r\n")
      append("--$boundary\r\n")
      append("Content-Disposition: form-data; name=\"file\"; filename=\"${quoted(name)}\"\r\n")
      append("Content-Type: ${mime ?: "application/octet-stream"}\r\n\r\n")
    }.toByteArray()
    val tail = "\r\n--$boundary--\r\n".toByteArray()
    try {
      call.doOutput = true
      call.setRequestProperty("content-type", "multipart/form-data; boundary=$boundary")
      if (size != null && size >= 0) call.setFixedLengthStreamingMode(head.size + size + tail.size) else call.setChunkedStreamingMode(CHUNK)
      call.outputStream.use { out ->
        out.write(head)
        val buffer = ByteArray(CHUNK)
        var sent = 0L
        progress(if (size != null && size > 0) 0f else null)
        body.use { input ->
          while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            sent += n
            progress(if (size != null && size > 0) (sent.toFloat() / size).coerceIn(0f, 1f) else null)
          }
        }
        out.write(tail)
      }
      val code = connection.status(call)
      val text = (if (code in 200..299) call.inputStream else call.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
      if (code in 200..299) {
        val o = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
        val file = ChatFile.of(o)
        val named = (o?.get("conversation") as? JsonPrimitive)?.contentOrNull ?: conversation
        if (file != null && named != null) AttachOutcome.Kept(file, named) else AttachOutcome.Refused(code, null)
      } else {
        AttachOutcome.Refused(code, MedraAppsClient.errorText(text))
      }
    } catch (e: java.io.IOException) {
      // A server that closes the call while the file goes (a file over its limit) still answered: its words are read.
      val code = runCatching { call.responseCode }.getOrNull()
      if (code != null && code >= 400) {
        AttachOutcome.Refused(code, runCatching { call.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull()?.let(MedraAppsClient::errorText))
      } else {
        connection.failed()
        AttachOutcome.Unreachable
      }
    } finally {
      call.disconnect()
    }
  }

  /** Takes the file [id] out of [conversation]. False when the server did not. */
  suspend fun remove(conversation: String, id: String): Boolean =
    connection.request("DELETE", "/conversations/$conversation/attachments/$id")?.code in 200..299

  private fun quoted(name: String): String = name.replace("\\", "_").replace("\"", "'").replace("\r", " ").replace("\n", " ")

  companion object {
    private const val CHUNK = 1 shl 16
  }
}
