package dev.medra.app.ui.render.rich

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import dev.medra.app.ui.render.LoadState
import dev.medra.app.ui.render.layersFor
import dev.medra.app.ui.render.rememberFoundUrl
import dev.medra.app.ui.render.safeImageUrl

/**
 * A piece's picture: the one from the web when it has a valid https link (`image`), or else the one the backend
 * finds for `find`, and the named photo from the app's files
 * under it. The web picture comes into focus when it has loaded; while it loads, and if it never does, the photo is
 * what shows. With neither, nothing is drawn and the parent's tone stays. A bad link or a failed load is not an error
 * the person sees.
 */
@Composable
fun Picture(image: String?, photo: ImageBitmap?, description: String?, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop, find: String? = null, ratio: String? = null) {
  val found = rememberFoundUrl(find, image, ratio)
  val url = remember(image, found) { safeImageUrl(image) ?: found }
  var state by remember(url) { mutableStateOf(LoadState.Loading) }
  val layers = layersFor(url, photo != null, state)
  Box(modifier) {
    if (layers.photo && photo != null) RevealImage(photo, description, Modifier.matchParentSize(), contentScale)
    if (layers.remote && url != null) RemoteImage(url, description, Modifier.matchParentSize(), contentScale) { state = it }
  }
}

@Composable
private fun RemoteImage(url: String, description: String?, modifier: Modifier, contentScale: ContentScale, onState: (LoadState) -> Unit) {
  val context = LocalContext.current
  val request = remember(url) { ImageRequest.Builder(context).data(url).build() }
  var loaded by remember(url) { mutableStateOf(false) }
  val painter =
    rememberAsyncImagePainter(model = request, onState = { s ->
      val next = when (s) {
        is AsyncImagePainter.State.Success -> LoadState.Loaded
        is AsyncImagePainter.State.Error -> LoadState.Failed
        else -> LoadState.Loading
      }
      loaded = next == LoadState.Loaded
      onState(next)
    })
  RevealPainter(painter, description, modifier, contentScale, ready = loaded)
}
