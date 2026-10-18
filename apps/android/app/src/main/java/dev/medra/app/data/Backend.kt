package dev.medra.app.data

import java.net.HttpURLConnection
import java.net.URL

/**
 * Picks which backend address to use: the first candidate that answers, remembered for a while so a request does not
 * probe every time. When none answers it returns the first, so the request fails there and says so as it always did.
 */
class BackendPicker(
  private val probe: (String) -> Boolean,
  private val now: () -> Long = System::currentTimeMillis,
  private val rememberMillis: Long = 60_000,
) {
  private var chosen: String? = null
  private var at = 0L

  @Synchronized
  fun pick(urls: List<String>): String {
    val known = chosen
    if (known != null && known in urls && now() - at < rememberMillis) return known
    val found = urls.firstOrNull { probe(it) }
    chosen = found
    at = now()
    return found ?: urls.first()
  }

  @Synchronized fun forget() { chosen = null }
}

object Backend {
  private val picker = BackendPicker(::answers)
  fun pick(urls: List<String>): String = picker.pick(urls)

  /** The backend answers its schema quickly. A short timeout, so a tailnet that is off costs a second and a half, not the full wait. */
  private fun answers(base: String): Boolean =
    runCatching {
      (URL("$base/openapi.json").openConnection() as HttpURLConnection).run {
        connectTimeout = 1500
        readTimeout = 1500
        try { responseCode == 200 } finally { disconnect() }
      }
    }.getOrDefault(false)
}
