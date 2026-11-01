package dev.medra.app.ui.home

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.settings.HomeSettings
import dev.medra.app.settings.WallpaperSettings
import dev.medra.app.ui.motion.LocalMotion
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.medra.app.theme.LocalTheme

/**
 * What is behind the home. Plain is the surface tone. Drawn is one of [wallpapers]' shader presets in the light or dark
 * colours, never violet (violet means an agent at work), moving very slowly unless the look or less motion stops it, and
 * faded by the look's veil. A photo fades toward the surface tone by the look's dim, so icons and their names stay
 * readable on it in light and in dark.
 */
@Composable
fun HomeWallpaper(look: HomeLook, wallpapers: WallpaperSettings, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val dark = LocalTheme.current.dark
  when (look.wallpaper) {
    Wallpaper.Plain -> Box(modifier.fillMaxSize().background(colors.background))
    Wallpaper.Drawn -> {
      val preset = wallpapers.preset(look.preset)
      Box(modifier.fillMaxSize().background(colors.background)) {
        if (preset != null) {
          val moving = look.drift && !LocalMotion.current.reduced
          ShaderWallpaper(preset, dark, wallpapers, moving = moving, lowRes = true, modifier = Modifier.fillMaxSize())
        }
        if (look.veil > 0f) Box(Modifier.fillMaxSize().background(colors.background.copy(alpha = look.veil.coerceIn(0f, 1f))))
      }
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

/**
 * How much glass shows under what sits over a photo wallpaper (or a drawn one whose preset asks for it): the veil and the
 * hairline as alphas. Both are 0 on a plain wallpaper and a calm drawn one, where nothing changes.
 */
data class PhotoGlass(val veil: Float = 0f, val hairline: Float = 0f) {
  val shows: Boolean get() = veil > 0f || hairline > 0f
}

/** The glass for [look]'s wallpaper, at [shown] of its strength (the dock and the bar fade it with the wallpaper). */
fun HomeSettings.photoGlass(look: HomeLook, shown: Float = 1f): PhotoGlass {
  val glass = look.wallpaper == Wallpaper.Photo || (look.wallpaper == Wallpaper.Drawn && wallpapers.preset(look.preset)?.glass == true)
  return if (glass) PhotoGlass(glassAlpha * shown, glassHairlineAlpha * shown) else PhotoGlass()
}

/**
 * Text over a photo sits on glass (DESIGN.md): the surface tone at [glass]'s veil with a hairline, drawn behind the content,
 * [insetX] and [insetY] in from its edges. It takes no room, so the layout is the same with and without a photo.
 */
@Composable
fun Modifier.photoGlass(glass: PhotoGlass, corner: Dp, insetX: Dp = 0.dp, insetY: Dp = 0.dp): Modifier {
  if (!glass.shows) return this
  val colors = MaterialTheme.colorScheme
  val veil = colors.surface.copy(alpha = glass.veil)
  val line = colors.onSurface.copy(alpha = glass.hairline)
  return drawBehind {
    val ix = insetX.toPx()
    val iy = insetY.toPx()
    val box = Size((size.width - 2 * ix).coerceAtLeast(0f), (size.height - 2 * iy).coerceAtLeast(0f))
    if (box.width <= 0f || box.height <= 0f) return@drawBehind
    val r = minOf(corner.toPx(), box.width / 2, box.height / 2)
    drawRoundRect(veil, topLeft = Offset(ix, iy), size = box, cornerRadius = CornerRadius(r))
    val stroke = 1.dp.toPx()
    drawRoundRect(line, topLeft = Offset(ix + stroke / 2, iy + stroke / 2), size = Size(box.width - stroke, box.height - stroke), cornerRadius = CornerRadius((r - stroke / 2).coerceAtLeast(0f)), style = Stroke(stroke))
  }
}

/**
 * A tray's own [tone], or glass when the wallpaper behind asks for it (DESIGN.md: over colour, glass, never a solid panel cut
 * into the colour). Every piece of the home that brings a tray of its own (the ask bar, the all-apps button) draws it through
 * here; the blocks without one get [photoGlass] round them.
 */
@Composable
fun Modifier.trayOrGlass(glass: PhotoGlass, tone: androidx.compose.ui.graphics.Color, corner: Dp): Modifier =
  if (glass.shows) photoGlass(glass, corner) else background(tone, androidx.compose.foundation.shape.RoundedCornerShape(corner))

/**
 * The photos already decoded, by file and sample, so coming back to the home does not read and decode the picture again.
 * A new photo is a new file (its name has the time), so a path never holds two pictures. Sized in bytes, it holds the one
 * in use and, briefly, the one being replaced.
 */
internal object WallpaperCache {
  private val pictures = object : android.util.LruCache<String, ImageBitmap>(WALLPAPER_CACHE_BYTES) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
  }

  fun key(path: String, sample: Int) = "$sample|$path"
  fun get(path: String, sample: Int): ImageBitmap? = pictures.get(key(path, sample))
  fun put(path: String, sample: Int, picture: ImageBitmap) { pictures.put(key(path, sample), picture) }
}

/** The room the decoded wallpapers may take together (64 MB: a screen-sized photo is about 12 MB). */
private const val WALLPAPER_CACHE_BYTES = 64 * 1024 * 1024

/** The photo at [path], read off the main thread the first time and kept after, [sample] times smaller on each side (more than 1 for a swatch). */
@Composable
internal fun rememberWallpaper(path: String?, sample: Int = 1): ImageBitmap? {
  val state = remember(path, sample) { mutableStateOf(path?.let { WallpaperCache.get(it, sample) }) }
  LaunchedEffect(path, sample) {
    if (path == null || state.value != null) return@LaunchedEffect
    state.value = withContext(Dispatchers.IO) {
      runCatching { BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap() }.getOrNull()
    }?.also { WallpaperCache.put(path, sample, it) }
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
