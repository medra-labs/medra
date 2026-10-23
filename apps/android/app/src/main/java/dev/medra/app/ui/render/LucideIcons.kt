package dev.medra.app.ui.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.PathParser as AndroidPathParser
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * The whole Lucide set, drawn by the app itself: `assets/lucide/icons.json` holds every icon of one Lucide release as SVG
 * path strings on its 24-unit grid, with the old names that still mean an icon. `scripts/lucide-index.py` writes it, and
 * the server's index for the app maker from the same release, so any icon the server names can be drawn here. A name the
 * set does not have draws nothing ([lucide]) or the fallback an app icon asks for.
 */
object Lucide {
  /** The file in the app's assets. */
  const val ASSET = "lucide/icons.json"

  /** Names the contract used before the set renamed them, kept here because the set's own aliases point elsewhere. */
  private val renamed = mapOf("sliders" to "sliders-horizontal", "circle-help" to "circle-question-mark")

  private class Set(val icons: Map<String, List<String>>, val aliases: Map<String, String>)

  @Volatile private var set: Set? = null
  private val vectors = ConcurrentHashMap<String, ImageVector>()

  private fun set(context: Context): Set =
    set ?: synchronized(this) {
      set ?: read(context).also { set = it }
    }

  private fun read(context: Context): Set {
    val text = runCatching { context.assets.open(ASSET).bufferedReader().use { it.readText() } }.getOrNull() ?: return Set(emptyMap(), emptyMap())
    val root = Json.parseToJsonElement(text).jsonObject
    val icons = (root["icons"] as? JsonObject).orEmpty().mapValues { (_, v) -> (v as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty() }
    val aliases = (root["aliases"] as? JsonObject).orEmpty().mapValues { (_, v) -> (v as? JsonPrimitive)?.content.orEmpty() }
    return Set(icons, aliases)
  }

  /** Reads the set ahead of the first screen that needs it, off the main thread. */
  fun warm(context: Context) {
    set(context.applicationContext)
  }

  /** The name the set draws [name] under ("smile" is "face-slightly-smiling"), or null when it has no such icon. */
  fun canonical(context: Context, name: String?): String? {
    if (name.isNullOrBlank()) return null
    val s = set(context.applicationContext)
    val wanted = renamed[name] ?: name
    return when {
      wanted in s.icons -> wanted
      s.aliases[wanted] in s.icons -> s.aliases[wanted]
      else -> null
    }
  }

  fun has(context: Context, name: String?): Boolean = canonical(context, name) != null

  /** How many icons the set has. */
  fun size(context: Context): Int = set(context.applicationContext).icons.size

  /** The icon's shapes as path strings; a filled one starts with "!". */
  fun paths(context: Context, name: String?): List<String>? = canonical(context, name)?.let { set(context.applicationContext).icons[it] }

  /** The icon as a vector, stroked as Lucide draws it (2 units, round ends and joins), in black for a tint to colour. */
  fun vector(context: Context, name: String?): ImageVector? {
    val key = canonical(context, name) ?: return null
    vectors[key]?.let { return it }
    val builder = ImageVector.Builder(key, 24.dp, 24.dp, 24f, 24f)
    for (raw in set(context.applicationContext).icons[key].orEmpty()) {
      val filled = raw.startsWith("!")
      val nodes = runCatching { PathParser().parsePathString(raw.removePrefix("!")).toNodes() }.getOrNull() ?: continue
      builder.addPath(
        nodes,
        fill = if (filled) SolidColor(Color.Black) else null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
      )
    }
    return builder.build().also { vectors[key] = it }
  }

  /**
   * The icon drawn into [canvas] in a square of [sizePx] at ([left], [top]), in [color], for what draws outside Compose
   * (a widget, a shortcut, the recents card). False when the set has no such icon.
   */
  fun draw(context: Context, name: String?, canvas: Canvas, left: Float, top: Float, sizePx: Float, color: Int): Boolean {
    val shapes = paths(context, name) ?: return false
    val scale = sizePx / 24f
    val matrix = Matrix().apply { setScale(scale, scale); postTranslate(left, top) }
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      style = Paint.Style.STROKE
      strokeWidth = 2f * scale
      strokeCap = Paint.Cap.ROUND
      strokeJoin = Paint.Join.ROUND
      this.color = color
    }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = color }
    for (raw in shapes) {
      val path = runCatching { AndroidPathParser.createPathFromPathData(raw.removePrefix("!")) }.getOrNull() ?: continue
      path.transform(matrix)
      if (raw.startsWith("!")) canvas.drawPath(path, fill)
      canvas.drawPath(path, stroke)
    }
    return true
  }

  /** The icon alone as a picture of [sizePx], in [color] on nothing; the [fallback] when the set has no [name]. */
  fun bitmap(context: Context, name: String?, sizePx: Int, color: Int, fallback: String? = null): Bitmap? {
    val shown = canonical(context, name) ?: canonical(context, fallback) ?: return null
    val bitmap = Bitmap.createBitmap(sizePx.coerceAtLeast(1), sizePx.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    draw(context, shown, Canvas(bitmap), 0f, 0f, sizePx.toFloat(), color)
    return bitmap
  }
}

/** An icon of the contract, by name ("cloud-rain"), from the whole Lucide set; null for a name the set does not have. */
@Composable
fun lucide(name: String?): Painter? {
  if (name == null) return null
  val context = LocalContext.current
  val vector = remember(name) { Lucide.vector(context, name) } ?: return null
  return rememberVectorPainter(vector)
}
