package dev.medra.app.ui.home

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What is behind the home. Plain is the surface tone. Aurora is a soft, still light in greys: it never moves and has no violet,
 * so it is not read as an agent at work (the moving violet aurora means that). A photo fades toward the surface tone by the
 * look's dim, so icons and their names stay readable on it in light and in dark.
 */
@Composable
fun HomeWallpaper(look: HomeLook, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val dark = isSystemInDarkTheme()
  when (look.wallpaper) {
    Wallpaper.Plain -> Box(modifier.fillMaxSize().background(colors.background))
    Wallpaper.Aurora -> {
      val ink = colors.onSurface
      val a = if (dark) 0.10f else 0.07f
      Box(
        modifier.fillMaxSize().background(colors.background).drawBehind {
          drawRect(Brush.radialGradient(listOf(ink.copy(alpha = a), ink.copy(alpha = 0f)), center = Offset(size.width * 0.15f, size.height * 0.12f), radius = size.width * 0.95f))
          drawRect(Brush.radialGradient(listOf(ink.copy(alpha = a * 0.8f), ink.copy(alpha = 0f)), center = Offset(size.width * 0.95f, size.height * 0.55f), radius = size.width * 0.85f))
          drawRect(Brush.radialGradient(listOf(ink.copy(alpha = a * 0.6f), ink.copy(alpha = 0f)), center = Offset(size.width * 0.35f, size.height * 0.98f), radius = size.width * 0.8f))
        },
      )
    }
    Wallpaper.Photo -> {
      val picture = rememberWallpaper(look.photo)
      Box(modifier.fillMaxSize().background(colors.background)) {
        picture?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Box(Modifier.fillMaxSize().background(colors.background.copy(alpha = look.dim.coerceIn(0f, 1f))))
      }
    }
  }
}

@Composable
private fun rememberWallpaper(path: String?): ImageBitmap? {
  val state = remember(path) { mutableStateOf<ImageBitmap?>(null) }
  LaunchedEffect(path) {
    if (path == null) return@LaunchedEffect
    state.value = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull() }
  }
  return state.value
}

/**
 * Copies a photo the person picked into the app's own storage, no bigger than [maxPx] on its long side, so the home does not
 * depend on a permission the picker gave for a while. The one kept before is deleted. Returns the new file's path.
 */
suspend fun keepWallpaper(context: Context, uri: Uri, maxPx: Int, previous: String?): String? = withContext(Dispatchers.IO) {
  runCatching {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
    val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return@runCatching null
    val dir = File(context.filesDir, "home").apply { mkdirs() }
    val file = File(dir, "wallpaper-${System.currentTimeMillis()}.jpg")
    file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
    previous?.let { p -> File(p).takeIf { it.parentFile == dir && it != file }?.delete() }
    file.absolutePath
  }.getOrNull()
}
