package dev.medra.app.ui.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.medra.app.data.Lookup
import dev.medra.app.data.PictureFinder
import dev.medra.app.data.PictureLookupClient

/**
 * Where a `find` is resolved. Unset (previews, tests, scenarios with no backend) nothing is looked up and the piece
 * keeps its named photo or its tone.
 */
val LocalPictureFinder = compositionLocalOf<PictureFinder?> { null }

/** The finder of the app's session: one for the whole process, so a screen drawn again finds its pictures in memory. */
val sessionPictureFinder: PictureFinder by lazy { PictureFinder(PictureLookupClient()::lookup) }

/**
 * The https link the backend found for [find], or null while it is being asked, when nothing was found, or when
 * there is no finder. Skipped when the piece already has a valid [image], which wins.
 */
@Composable
fun rememberFoundUrl(find: String?, image: String?, ratio: String? = null): String? {
  val finder = LocalPictureFinder.current
  val wanted = if (safeImageUrl(image) != null) null else find
  fun known(): String? = (finder?.cached(wanted, ratio) as? Lookup.Found)?.imageUrl?.let(::safeImageUrl)
  var url by remember(finder, wanted, ratio) { mutableStateOf(known()) }
  LaunchedEffect(finder, wanted, ratio) {
    if (finder != null && wanted != null && url == null) url = (finder.find(wanted, ratio) as? Lookup.Found)?.imageUrl?.let(::safeImageUrl)
  }
  return url
}
