package dev.medra.app.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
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
import androidx.compose.foundation.layout.wrapContentHeight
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
  const val CLOCK = "clock"
  const val TEXT = "text"
  const val COUNTER = "counter"

  /** The kinds a person may add, in the order the picker lists them. */
  val kinds: List<String> = listOf(IMAGE, CLOCK, TEXT, COUNTER)

  /** The size a kind takes when it is first placed, in cells. */
  fun size(kind: String): Pair<Int, Int> = when (kind) { IMAGE -> 2 to 2; CLOCK -> 4 to 1; COUNTER -> 2 to 1; else -> 4 to 1 }

  /** The name of a kind, for its popup, TalkBack and the picker. */
  fun name(kind: String): Int = when (kind) { IMAGE -> dev.medra.app.R.string.piece_image; CLOCK -> dev.medra.app.R.string.piece_clock; TEXT -> dev.medra.app.R.string.piece_text; COUNTER -> dev.medra.app.R.string.piece_counter; else -> dev.medra.app.R.string.widget_label }

  /** The Lucide icon the picker draws for a kind. */
  fun icon(kind: String): String = when (kind) { IMAGE -> "image"; CLOCK -> "clock"; TEXT -> "type"; COUNTER -> "hash"; else -> "layout-template" }

  /** How the image fills its piece: `fill` crops to cover it, `fit` shows all of it. A value that is not one of them is `fill`. */
  fun fit(values: Map<String, String>): ContentScale = if (values["fit"] == "fit") ContentScale.Fit else ContentScale.Crop

  /** The number a counter shows: what it was last set to, never below zero, and zero when the value is missing or not a number. */
  fun countOf(values: Map<String, String>): Int = (values["count"]?.toIntOrNull() ?: 0).coerceAtLeast(0)

  /** The values of a counter after one more tap. */
  fun counted(values: Map<String, String>): Map<String, String> = mapOf("count" to (countOf(values) + 1).toString())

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

  /** The same as [keep] for a picture already in memory (one an agent had fetched): smaller than the screen, as a JPEG in the pieces' folder. */
  suspend fun keepBytes(context: Context, bytes: ByteArray, maxSide: Int = 1600): String? = withContext(Dispatchers.IO) {
    runCatching {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
      if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
      val sample = generateSequence(1) { it * 2 }.takeWhile { maxOf(bounds.outWidth, bounds.outHeight) / (it * 2) >= maxSide }.last()
      val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@runCatching null
      val name = UUID.randomUUID().toString().take(8) + ".jpg"
      File(folder(context), name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
      name
    }.getOrNull()
  }

  fun fileOf(context: Context, item: HomeItem.Generic): File? = item.values["file"]?.let { File(folder(context), it) }?.takeIf { it.exists() }
}

/** One generic piece, drawn by its kind. */
@Composable
internal fun GenericView(item: HomeItem.Generic, settings: WidgetSettings, modifier: Modifier = Modifier, onChange: (Map<String, String>) -> Unit = {}) {
  when (item.kind) {
    GenericPieces.IMAGE -> ImagePiece(item, settings, modifier)
    GenericPieces.CLOCK -> ClockPiece(item, modifier)
    GenericPieces.TEXT -> TextPiece(item, modifier)
    GenericPieces.COUNTER -> CounterPiece(item, modifier, onChange)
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

/** The colour a text piece takes: `#RRGGBB` when its values hold one, otherwise the home's own text colour. */
internal fun pieceInk(values: Map<String, String>, fallback: Color): Color =
  values["color"]?.takeIf { Regex("#[0-9a-fA-F]{6}").matches(it) }?.let { Color(0xFF000000 or it.drop(1).toLong(16)) } ?: fallback

/** The time, large, in the piece's room; it follows the phone's 12 or 24 hour setting and changes on the minute. */
@Composable
private fun ClockPiece(item: HomeItem.Generic, modifier: Modifier) {
  val context = androidx.compose.ui.platform.LocalContext.current
  var now by remember { mutableStateOf(java.util.Date()) }
  LaunchedEffect(Unit) {
    while (true) {
      now = java.util.Date()
      kotlinx.coroutines.delay(60_000L - System.currentTimeMillis() % 60_000L + 50L)
    }
  }
  val text = android.text.format.DateFormat.getTimeFormat(context).format(now)
  BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
    val size: TextUnit = (minOf(maxHeight.value * 0.8f, maxWidth.value / 3.2f)).coerceAtLeast(14f).sp
    Text(text, color = pieceInk(item.values, MaterialTheme.colorScheme.onBackground), fontSize = size, fontWeight = FontWeight.Light, maxLines = 1, softWrap = false)
  }
}

/** A number that goes up by one with each tap, with a name over it when the person gave one. */
@Composable
private fun CounterPiece(item: HomeItem.Generic, modifier: Modifier, onChange: (Map<String, String>) -> Unit) {
  val label = item.values["text"].orEmpty()
  val ink = pieceInk(item.values, MaterialTheme.colorScheme.onBackground)
  BoxWithConstraints(
    modifier.fillMaxSize().clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { onChange(GenericPieces.counted(item.values)) },
    contentAlignment = Alignment.CenterStart,
  ) {
    val number = (minOf(maxHeight.value * if (label.isBlank()) 0.8f else 0.6f, maxWidth.value / 2.4f)).coerceAtLeast(14f).sp
    val small = (maxHeight.value * 0.2f).coerceIn(11f, 16f).sp
    androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
      if (label.isNotBlank()) dev.medra.app.ui.components.FadingText(label, style = androidx.compose.ui.text.TextStyle(fontSize = small), color = ink.copy(alpha = 0.7f))
      Text(GenericPieces.countOf(item.values).toString(), color = ink, fontSize = number, fontWeight = FontWeight.Light, maxLines = 1, softWrap = false)
    }
  }
}

/** A line or two of the person's own words. */
@Composable
private fun TextPiece(item: HomeItem.Generic, modifier: Modifier) {
  val text = item.values["text"].orEmpty()
  val align = when (item.values["align"]) { "center" -> TextAlign.Center; "end" -> TextAlign.End; else -> TextAlign.Start }
  BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
    val size = (maxHeight.value * if (text.length > 40) 0.28f else 0.42f).coerceIn(14f, 48f).sp
    // Words that run past two lines fade at the end of the second, never end in dots.
    dev.medra.app.ui.components.FadingLines(
      text,
      maxLines = 2,
      style = androidx.compose.ui.text.TextStyle(fontSize = size, fontWeight = FontWeight.Medium),
      color = pieceInk(item.values, MaterialTheme.colorScheme.onBackground),
      textAlign = align,
      modifier = Modifier.fillMaxSize().wrapContentHeight(Alignment.CenterVertically),
    )
  }
}

/** Asks for the words of a text piece; [onDone] gets them, or null when the person backs out. */
@Composable
internal fun TextPieceDialog(initial: String = "", onDone: (String?) -> Unit) {
  var words by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(initial) }
  androidx.compose.material3.AlertDialog(
    onDismissRequest = { onDone(null) },
    title = { Text(androidx.compose.ui.res.stringResource(dev.medra.app.R.string.piece_text)) },
    text = { androidx.compose.material3.OutlinedTextField(words, { words = it.take(200) }, singleLine = false, maxLines = 3) },
    confirmButton = { androidx.compose.material3.TextButton({ onDone(words) }) { Text(androidx.compose.ui.res.stringResource(android.R.string.ok)) } },
    dismissButton = { androidx.compose.material3.TextButton({ onDone(null) }) { Text(androidx.compose.ui.res.stringResource(android.R.string.cancel)) } },
  )
}
