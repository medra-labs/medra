package dev.medra.app.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import dev.medra.app.data.AppEntry
import dev.medra.app.ui.apps.MiniAppIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.medra.app.theme.LocalTheme

/** The icons already drawn, so a quick scroll through the drawer does not read them from the system again. */
private object AppIcons {
  val cache = LruCache<String, ImageBitmap>(160)
  /** The one-colour layer of an app's adaptive icon (Android 13 and later), for the dark, tinted and clear styles. */
  val mono = LruCache<String, ImageBitmap>(160)
  /** Apps known to have no one-colour layer, so it is not looked for again. */
  val noMono = HashSet<String>()
}

private fun Context.loadIcon(pkg: String): ImageBitmap? {
  val drawable: Drawable = runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull() ?: return null
  return runCatching { drawable.toBitmap().asImageBitmap() }.getOrNull()?.also { AppIcons.cache.put(pkg, it) }
}

/**
 * The app's one-colour glyph, cut out of its adaptive icon's monochrome layer: the layer is 108 units with the 72 in the middle
 * shown, so it is drawn half as big again and centred. Null when the app has none.
 */
private fun Context.loadMono(pkg: String, px: Int): ImageBitmap? {
  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || pkg in AppIcons.noMono) return null
  val adaptive = runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull() as? AdaptiveIconDrawable
  val mono = adaptive?.monochrome
  if (mono == null) { AppIcons.noMono.add(pkg); return null }
  return runCatching {
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val inset = px / 4
    mono.setBounds(-inset, -inset, px + inset, px + inset)
    mono.draw(Canvas(bmp))
    bmp.asImageBitmap()
  }.getOrNull()?.also { AppIcons.mono.put(pkg, it) }
}

/**
 * Reads the icons of [packages] into the cache that [AppIconImage] draws from, off the main thread, so a home that draws
 * for the first time (a cold start) has the dock's icons at once instead of filling them in one by one. [glyphPx], when
 * the home's icon style draws the one-colour glyph, reads that too at this size.
 */
suspend fun warmAppIcons(context: Context, packages: Collection<String>, glyphPx: Int? = null) = withContext(Dispatchers.Default) {
  for (pkg in packages) {
    if (AppIcons.cache.get(pkg) == null) context.loadIcon(pkg)
    if (glyphPx != null && AppIcons.mono.get(pkg) == null) context.loadMono(pkg, glyphPx)
  }
}

/** The colour of the tinted style: the person's, or a neutral slate. Violet is never offered, it stays for agents. */
fun tintColor(tint: Long?): Color = Color(tint ?: 0xFF6B7280)

/** A colour filter that turns a picture grey and then takes [tint]'s colour, for icons that have no one-colour layer. */
private fun greyThrough(tint: Color, alpha: Float = 1f): ColorFilter {
  val r = 0.299f
  val g = 0.587f
  val b = 0.114f
  return ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    r * tint.red, g * tint.red, b * tint.red, 0f, 0f,
    r * tint.green, g * tint.green, b * tint.green, 0f, 0f,
    r * tint.blue, g * tint.blue, b * tint.blue, 0f, 0f,
    0f, 0f, 0f, alpha, 0f,
  )))
}

/** What an icon is drawn on and with, in a style: the tile behind it and the colour of its glyph. */
internal data class IconPaint(val tile: Color, val glyph: Color, val hairline: Color?)

@Composable
internal fun iconPaint(style: IconStyle, tint: Long?): IconPaint? {
  val dark = LocalTheme.current.dark
  val colors = MaterialTheme.colorScheme
  return when (style) {
    IconStyle.Default -> null
    IconStyle.Dark -> IconPaint(Color(0xFF1C1D20), Color(0xFFE4E5E8), null)
    IconStyle.Tinted -> tintColor(tint).let { t -> IconPaint(if (dark) Color(0xFF1C1D20) else t.copy(alpha = 0.16f).compositeOverSurface(colors.surface), t, null) }
    IconStyle.Clear -> IconPaint(colors.onSurface.copy(alpha = if (dark) 0.10f else 0.06f), colors.onSurface.copy(alpha = 0.86f), colors.onSurface.copy(alpha = 0.14f))
  }
}

private fun Color.compositeOverSurface(surface: Color): Color {
  val a = alpha
  return Color(red * a + surface.red * (1 - a), green * a + surface.green * (1 - a), blue * a + surface.blue * (1 - a), 1f)
}

/**
 * An app's icon in the home's icon style. Default draws the launcher icon as it comes. Dark, Tinted and Clear draw the app's
 * one-colour glyph on a tile (dark, a tone of the tint, or clear glass with a hairline); an app with no glyph is drawn grey
 * through the same colour. It is read off the main thread the first time and kept after.
 */
@Composable
internal fun AppIconImage(app: AppEntry, modifier: Modifier = Modifier, size: Dp = 52.dp, style: IconStyle = IconStyle.Default, tint: Long? = null) {
  val paint = iconPaint(style, tint)
  val shape = remember(size) { RoundedCornerShape(size * 0.28f) }
  val mini = app.mini
  if (mini != null) {
    // The home's own style (dark, tinted, clear) makes every icon alike; as icons come, a Medra app takes its own look.
    MiniAppIcon(mini.icon, size, modifier, paused = mini.paused, hue = mini.hue, styled = paint?.let { dev.medra.app.ui.apps.AppIconPaint(it.tile, it.glyph) })
    return
  }
  val context = LocalContext.current.applicationContext
  // The icon belongs to the package it was read for: a slot that is given another app (the dock after one leaves) must not keep
  // the old app's picture while the new one is read, so the state is made again for each package.
  val icon = remember(app.packageName) { mutableStateOf(AppIcons.cache.get(app.packageName)) }
  LaunchedEffect(app.packageName) {
    if (icon.value == null) icon.value = withContext(Dispatchers.Default) { context.loadIcon(app.packageName) }
  }
  if (paint == null) {
    Box(modifier.size(size)) {
      icon.value?.let { Image(bitmap = it, contentDescription = null, modifier = Modifier.size(size)) }
    }
    return
  }
  val px = remember(size) { (size.value * context.resources.displayMetrics.density).toInt().coerceAtLeast(1) }
  val mono = remember(app.packageName) { mutableStateOf(AppIcons.mono.get(app.packageName)) }
  LaunchedEffect(app.packageName, px) {
    if (mono.value == null) mono.value = withContext(Dispatchers.Default) { context.loadMono(app.packageName, px) }
  }
  Box(
    modifier.size(size).background(paint.tile, shape).then(if (paint.hairline != null) Modifier.border(1.dp, paint.hairline, shape) else Modifier),
    contentAlignment = Alignment.Center,
  ) {
    val glyph = mono.value
    if (glyph != null) {
      Image(bitmap = glyph, contentDescription = null, modifier = Modifier.size(size), colorFilter = ColorFilter.tint(paint.glyph, BlendMode.SrcIn))
    } else {
      // No glyph to draw: the whole icon, smaller and grey through the style's colour.
      icon.value?.let { Image(bitmap = it, contentDescription = null, modifier = Modifier.size(size * 0.78f).alpha(0.92f), colorFilter = greyThrough(paint.glyph)) }
    }
  }
}
