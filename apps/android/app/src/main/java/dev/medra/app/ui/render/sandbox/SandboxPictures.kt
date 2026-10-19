package dev.medra.app.ui.render.sandbox

import android.util.Base64
import dev.medra.app.data.Lookup
import dev.medra.app.data.PictureFinder
import dev.medra.app.ui.render.safeImageUrl
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A part's pictures (`medra.image(find)` and `data-find`, docs/SANDBOX.md). The backend finds the picture as it does for
 * a piece's `find`; the phone fetches it outside the WebView and hands the part a data: address, so the part's page never
 * reaches a host and the person is not asked about one. Anything that goes wrong is a picture that is not there (null).
 */
object SandboxPictures {
  /** The links worth fetching for what the backend found, the small one first. */
  fun candidates(found: Lookup): List<String> =
    if (found is Lookup.Found) listOfNotNull(safeImageUrl(found.thumbnailUrl), safeImageUrl(found.imageUrl)).distinct() else emptyList()

  /** A picture as a data: address, or null when it is not an image or is larger than [maxBytes]. */
  fun dataUrl(bytes: ByteArray, type: String?, maxBytes: Int): String? {
    val kind = type?.substringBefore(';')?.trim()?.lowercase()
    if (kind == null || !kind.startsWith("image/") || bytes.isEmpty() || bytes.size > maxBytes) return null
    return "data:$kind;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
  }

  suspend fun find(finder: PictureFinder?, find: String?, ratio: String?, maxBytes: Int, download: suspend (String, Int) -> Pair<ByteArray, String?>? = ::download): String? {
    if (finder == null || find.isNullOrBlank()) return null
    for (url in candidates(finder.find(find, ratio))) {
      val got = runCatching { download(url, maxBytes) }.getOrNull() ?: continue
      dataUrl(got.first, got.second, maxBytes)?.let { return it }
    }
    return null
  }

  private suspend fun download(url: String, maxBytes: Int): Pair<ByteArray, String?>? = withContext(Dispatchers.IO) {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
      connection.connectTimeout = 10_000
      connection.readTimeout = 15_000
      connection.instanceFollowRedirects = true
      if (connection.responseCode != 200 || connection.contentLengthLong > maxBytes) return@withContext null
      // Read one byte past the limit at most, so a picture that is too large is known without reading it all.
      val out = java.io.ByteArrayOutputStream()
      connection.inputStream.use { input ->
        val buffer = ByteArray(16 * 1024)
        while (out.size() <= maxBytes) {
          val n = input.read(buffer)
          if (n < 0) break
          out.write(buffer, 0, n)
        }
      }
      if (out.size() > maxBytes) null else out.toByteArray() to connection.contentType
    } finally {
      connection.disconnect()
    }
  }
}
