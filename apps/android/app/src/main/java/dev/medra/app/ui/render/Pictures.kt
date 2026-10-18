package dev.medra.app.ui.render

import android.content.Context
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import dev.medra.app.settings.ImageSettings
import java.net.URI
import okio.Path.Companion.toOkioPath

// Pictures from the web: which links are fetched, what is on screen while one loads or fails, and the loader.
// The logic is plain Kotlin so it is tested on the JVM; Compose and Coil only draw what it decides.

/**
 * The link to fetch, or null when it is not one to fetch: only https, with a host, no credentials in it, and no
 * longer than the setting. Anything else counts as no picture, and the piece shows its named photo or the plain tone.
 */
fun safeImageUrl(raw: String?, settings: ImageSettings = ImageSettings()): String? {
  val text = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= settings.maxUrlLength } ?: return null
  val uri = try { URI(text) } catch (_: Exception) { return null }
  if (!"https".equals(uri.scheme, ignoreCase = true)) return null
  if (uri.host.isNullOrBlank() || uri.rawUserInfo != null) return null
  return text
}

enum class LoadState { Loading, Loaded, Failed }

/** What to draw for a picture: the named photo underneath, the remote picture over it. */
data class Layers(val photo: Boolean, val remote: Boolean)

/**
 * `image` wins over `find`, and `photo` is the fallback: the photo stays under the remote picture while it loads, so the picture
 * comes in over something, and it is all that shows when the picture failed or there is no valid link.
 */
fun layersFor(url: String?, hasPhoto: Boolean, state: LoadState): Layers =
  Layers(photo = hasPhoto, remote = url != null && state != LoadState.Failed)

/** Whether a piece has anything to draw as a picture: a valid link, a `find` to look up, or a bundled photo that was found. */
fun hasPicture(image: String?, photo: Any?, find: String? = null): Boolean = safeImageUrl(image) != null || photo != null || !find.isNullOrBlank()

/** The loader for pictures from the web, with the disk cache the settings ask for. Errors end as a failed state, not a throw. */
fun pictureLoader(context: Context, settings: ImageSettings = ImageSettings()): ImageLoader =
  ImageLoader.Builder(context)
    .memoryCache { MemoryCache.Builder().maxSizePercent(context, settings.memoryCachePercent.coerceIn(0.0, 1.0)).build() }
    .diskCache {
      if (settings.diskCacheMegabytes <= 0) null
      else DiskCache.Builder().directory(context.cacheDir.resolve("pictures").toOkioPath()).maxSizeBytes(settings.diskCacheMegabytes * 1024L * 1024L).build()
    }
    .build()
