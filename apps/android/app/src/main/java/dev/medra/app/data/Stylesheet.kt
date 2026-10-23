package dev.medra.app.data

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** What one ask for the stylesheet came to: a new copy (with its tag), the same as kept, or nothing usable. */
sealed interface StylesheetReply {
  data class New(val css: String, val tag: String?) : StylesheetReply
  data object Same : StylesheetReply
  data object Failed : StylesheetReply
}

/**
 * The parts' stylesheet (packages/contract/sandbox/medra.css: the tokens, colours and motion every free-form part and
 * generated app reads). It comes from the person's server (docs/DECISIONS.md, 2026-10-23), so tuning how apps look needs
 * no new APK: the phone keeps the last copy it got in [folder], asks again with its tag whenever the server is reached,
 * and uses the copy built into the APK ([builtIn]) until it has one of its own.
 */
class Stylesheet(private val folder: File, private val builtIn: () -> String) {
  private val file = File(folder, "medra.css")
  private val tagFile = File(folder, "medra.css.tag")
  private val _css = MutableStateFlow(kept() ?: builtIn())

  /** The stylesheet the parts use now. A new one makes the parts on screen draw again with it. */
  val css: StateFlow<String> = _css.asStateFlow()

  private fun kept(): String? = runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull()?.takeIf(::usable)

  /** The tag of the copy kept, to ask the server whether it changed. */
  fun tag(): String? = runCatching { tagFile.takeIf { it.isFile }?.readText()?.trim() }.getOrNull()?.takeIf { it.isNotEmpty() && kept() != null }

  /** Keeps what the server answered: a new copy replaces the kept one and the one in use; anything else changes nothing. */
  fun take(reply: StylesheetReply): Boolean {
    if (reply !is StylesheetReply.New || !usable(reply.css)) return false
    runCatching {
      folder.mkdirs()
      val next = File(folder, "medra.css.new")
      next.writeText(reply.css)
      if (!next.renameTo(file)) { file.writeText(reply.css); next.delete() }
      if (reply.tag != null) tagFile.writeText(reply.tag) else tagFile.delete()
    }
    _css.value = reply.css
    return true
  }

  /** Asks the server for the stylesheet, with the tag of the copy kept, and keeps a new one. True when it changed. */
  suspend fun refresh(connection: Connection): Boolean = take(fetch(connection, tag()))

  companion object {
    @Volatile private var shared: Stylesheet? = null

    fun install(stylesheet: Stylesheet) { shared = stylesheet }

    /** The app's stylesheet, or null before the application made it (a preview, a test). */
    fun shared(): Stylesheet? = shared

    /**
     * Whether [css] can stand for the stylesheet: it has the ground of both themes, which every part and the builder's
     * contrast checks read. An error page or an empty answer never replaces a working copy.
     */
    fun usable(css: String): Boolean = css.contains("--ground") && css.contains("data-theme=\"dark\"")

    /** The answer of GET /sandbox/medra.css, as [StylesheetReply]: 304 is the same copy, anything but a usable 200 is a failure. */
    fun reply(code: Int, body: String, tag: String?): StylesheetReply = when {
      code == 304 -> StylesheetReply.Same
      code == 200 && usable(body) -> StylesheetReply.New(body, tag)
      else -> StylesheetReply.Failed
    }

    suspend fun fetch(connection: Connection, tag: String?): StylesheetReply = withContext(Dispatchers.IO) {
      val call = connection.open("/sandbox/medra.css") ?: return@withContext StylesheetReply.Failed
      try {
        tag?.let { call.setRequestProperty("If-None-Match", it) }
        val code = connection.status(call)
        val body = if (code == 200) call.inputStream.bufferedReader().use { it.readText() } else ""
        reply(code, body, call.getHeaderField("ETag"))
      } catch (e: Exception) {
        if (e is CancellationException) throw e
        if (e is IOException) connection.failed()
        StylesheetReply.Failed
      } finally {
        call.disconnect()
      }
    }
  }
}
