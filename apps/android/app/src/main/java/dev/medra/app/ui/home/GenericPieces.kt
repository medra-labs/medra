package dev.medra.app.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.medra.app.settings.WidgetSettings
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The generic pieces of the home: ones that need no app and no agent, each a kind with a few named values kept in the item
 * ([HomeItem.Generic]). A new kind is one entry here, a view and a name, and none of the layout code changes. The image is
 * the first; a line of text, a clock and a counter are next (docs/plans/open-home.md).
 */
object GenericPieces {
  const val IMAGE = "image"

  /** The kinds a person may add, in the order the picker lists them. */
  val kinds: List<String> = listOf(IMAGE)

  /** The size a kind takes when it is first placed, in cells. */
  fun size(kind: String): Pair<Int, Int> = when (kind) { IMAGE -> 2 to 2; else -> 2 to 1 }

  /** The name of a kind, for its popup, TalkBack and the picker. */
  fun name(kind: String): Int = when (kind) { IMAGE -> dev.medra.app.R.string.piece_image; else -> dev.medra.app.R.string.widget_label }

  /** The Lucide icon the picker draws for a kind. */
  fun icon(kind: String): String = when (kind) { IMAGE -> "image"; else -> "layout-template" }

  /** How the image fills its piece: `fill` crops to cover it, `fit` shows all of it. A value that is not one of them is `fill`. */
  fun fit(values: Map<String, String>): ContentScale = if (values["fit"] == "fit") ContentScale.Fit else ContentScale.Crop

  private fun folder(context: Context): File = File(context.filesDir, "home/pieces").apply { mkdirs() }

  /**
   * Keeps a picture the person chose inside the app, smaller than the screen, so the piece does not depend on the photo
   * staying where it was. Returns the file's name, or null when the picture cannot be read.
   */
  suspend fun keep(context: Context, uri: Uri, maxSide: Int = 1600): String? = withContext(Dispatchers.IO) {
    runCatching {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
      val sample = generateSequence(1) { it * 2 }.takeWhile { maxOf(bounds.outWidth, bounds.outHeight) / (it * 2) >= maxSide }.last()
      val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return@runCatching null
      val name = UUID.randomUUID().toString().take(8) + ".jpg"
      File(folder(context), name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
      name
    }.getOrNull()
  }

  fun fileOf(context: Context, item: HomeItem.Generic): File? = item.values["file"]?.let { File(folder(context), it) }?.takeIf { it.exists() }
}

/** One generic piece, drawn by its kind. */
@Composable
internal fun GenericView(item: HomeItem.Generic, settings: WidgetSettings, modifier: Modifier = Modifier) {
  when (item.kind) {
    GenericPieces.IMAGE -> ImagePiece(item, settings, modifier)
    else -> Box(modifier.fillMaxSize())
  }
}

@Composable
private fun ImagePiece(item: HomeItem.Generic, settings: WidgetSettings, modifier: Modifier) {
  val context = androidx.compose.ui.platform.LocalContext.current
  var bitmap by remember(item.id) { mutableStateOf<Bitmap?>(null) }
  LaunchedEffect(item.values["file"]) {
    bitmap = withContext(Dispatchers.IO) { GenericPieces.fileOf(context, item)?.let { BitmapFactory.decodeFile(it.path) } }
  }
  val shape = RoundedCornerShape(settings.cornerDp.dp)
  Box(modifier.fillMaxSize().clip(shape)) {
    bitmap?.let { Image(it.asImageBitmap(), contentDescription = item.values["label"], contentScale = GenericPieces.fit(item.values), modifier = Modifier.fillMaxSize()) }
  }
}
