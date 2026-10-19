package dev.medra.app.widgets

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.medra.app.settings.WidgetSettings
import dev.medra.app.ui.render.scaleColor
import kotlin.math.max
import kotlin.math.min

/**
 * Measures a widget's text with the system's own font, as the launcher will draw it: the same sizes in sp, the same
 * font scale, the medium weight as `sans-serif-medium` (what Glance asks for). A small margin covers the launcher's
 * rounding.
 */
class PaintMeasure(resources: Resources, private val margin: Float = 0.97f) : TextMeasure {
  private val density = resources.displayMetrics.density
  private val fontScale = resources.configuration.fontScale.takeIf { it > 0f } ?: 1f
  private val regular = Typeface.create("sans-serif", Typeface.NORMAL)
  private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

  override fun measure(text: String, sp: Int, medium: Boolean, widthDp: Float): Measured {
    // Worked out outside apply: TextPaint has a `density` field of its own, which would shadow this one.
    val px = sp * fontScale * density
    val face = if (medium) this.medium else regular
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = px; typeface = face }
    val width = (widthDp * margin * density).toInt().coerceAtLeast(1)
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setIncludePad(true).build()
    val wordsFit = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.all { paint.measureText(it) <= width }
    return Measured(layout.lineCount, layout.height / density, wordsFit)
  }
}

/**
 * A picture for a widget in layers, since a bitmap cannot follow light and dark by itself: [track], [ink], [strong] and
 * [data] are masks the widget tints with Medra's day and night tones (the empty tone, the quiet ink, the ink, the data
 * hue); [fixed] is already in colours that mean the same in both, the better-or-worse scale. A week is drawn in ink, as
 * the app's own Bars piece is: today strong, the other days faint.
 */
class Layers(val track: Bitmap? = null, val ink: Bitmap? = null, val data: Bitmap? = null, val fixed: Bitmap? = null, val strong: Bitmap? = null)

/** Draws the pictures at [scale] pixels per dp, never more than [WidgetSettings.pictureMaxScale], so a widget stays small. */
class Pictures(density: Float, private val fontScale: Float = 1f, private val settings: WidgetSettings = WidgetSettings()) {
  private val scale = min(density, settings.pictureMaxScale)

  private fun bitmap(wDp: Float, hDp: Float): Pair<Bitmap, Canvas> {
    val b = Bitmap.createBitmap(max(1, (wDp * scale).toInt()), max(1, (hDp * scale).toInt()), Bitmap.Config.ARGB_8888)
    return b to Canvas(b)
  }

  private fun fill(alpha: Int = 255) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; this.alpha = alpha; style = Paint.Style.FILL }

  /** A glass, a little narrower at the foot, with its water at [share] of its height. At the goal the water takes the ok hue. */
  fun glass(wDp: Float, hDp: Float, share: Double): Layers {
    val (track, t) = bitmap(wDp, hDp)
    val w = track.width.toFloat()
    val h = track.height.toFloat()
    val inset = w * 0.12f
    val corner = w * 0.16f
    val body = Path().apply {
      moveTo(0f, 0f); lineTo(w, 0f); lineTo(w - inset, h - corner)
      quadTo(w - inset, h, w - inset - corner, h); lineTo(inset + corner, h)
      quadTo(inset, h, inset, h - corner); close()
    }
    t.drawPath(body, fill())
    val level = h * (1 - share.toFloat().coerceIn(0f, 1f))
    val (water, c) = bitmap(wDp, hDp)
    if (share > 0) {
      c.save(); c.clipPath(body)
      c.drawRect(0f, level, w, h, fill())
      c.restore()
    }
    // A hairline round the glass, so its shape reads on a light widget where the empty tone is close to the surface.
    val (rim, r) = bitmap(wDp, hDp)
    val line = scale * settings.glassRimDp
    r.drawPath(body, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; alpha = settings.glassRimAlpha; style = Paint.Style.STROKE; strokeWidth = line })
    return if (share >= 1.0) Layers(track = track, ink = rim, fixed = tinted(water, scaleColor(1.0))) else Layers(track = track, ink = rim, data = water)
  }

  /** A ring of [share] in the scale's colour for [score], on a faint track of the same colour. */
  fun ring(sizeDp: Float, share: Double, score: Double): Layers = Layers(fixed = ringBitmap(share, score, sizeDp))

  private fun ringBitmap(share: Double, score: Double, sizeDp: Float): Bitmap {
    val (b, c) = bitmap(sizeDp, sizeDp)
    val stroke = sizeDp * scale * settings.ringStrokeShare
    val color = scaleColor(score)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND }
    val box = RectF(stroke / 2, stroke / 2, b.width - stroke / 2, b.height - stroke / 2)
    paint.color = color.copy(alpha = settings.ringTrackAlpha).toArgb()
    c.drawArc(box, 0f, 360f, false, paint)
    paint.color = color.toArgb()
    val sweep = 360f * share.toFloat().coerceIn(0f, 1f)
    if (sweep > 0f) c.drawArc(box, -90f, sweep, false, paint)
    return b
  }

  /** A soft face: its colour and its mouth follow [score]; with no mood today it is the empty tone with a plain line. */
  fun face(sizeDp: Float, score: Double?): Layers {
    val (b, c) = bitmap(sizeDp, sizeDp)
    val s = b.width.toFloat()
    val features = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.07f; strokeCap = Paint.Cap.ROUND }
    val eyes = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    if (score == null) {
      val (inkB, ink) = bitmap(sizeDp, sizeDp)
      c.drawCircle(s / 2, s / 2, s / 2, fill())
      features.color = android.graphics.Color.WHITE; eyes.color = android.graphics.Color.WHITE
      drawFeatures(ink, s, 0.5, features, eyes)
      return Layers(track = b, ink = inkB)
    }
    c.drawCircle(s / 2, s / 2, s / 2, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = scaleColor(score).toArgb() })
    val featureInk = settings.faceInk.toInt()
    features.color = featureInk; eyes.color = featureInk
    drawFeatures(c, s, score, features, eyes)
    return Layers(fixed = b)
  }

  private fun drawFeatures(c: Canvas, s: Float, score: Double, line: Paint, dot: Paint) {
    c.drawCircle(s * 0.36f, s * 0.42f, s * 0.055f, dot)
    c.drawCircle(s * 0.64f, s * 0.42f, s * 0.055f, dot)
    val curve = ((score.toFloat() - 0.5f) * 2f) * s * 0.12f // up for a good day, down for a bad one
    val mouth = Path().apply { moveTo(s * 0.33f, s * 0.64f); quadTo(s * 0.5f, s * 0.64f + curve, s * 0.67f, s * 0.64f) }
    c.drawPath(mouth, line)
  }

  /** The week under a figure: [chart]'s days in [wDp] by [hDp], with each day's label under it. */
  fun chart(chart: Chart, wDp: Float, hDp: Float): Layers {
    val week = chart.week
    val n = week.values.size.coerceAtLeast(1)
    val (track, t) = bitmap(wDp, hDp)
    val (ink, i) = bitmap(wDp, hDp)
    val (strong, d) = bitmap(wDp, hDp)
    val (fixed, f) = bitmap(wDp, hDp)
    val w = track.width.toFloat()
    val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = settings.chartLabelSp * fontScale * scale; textAlign = Paint.Align.CENTER }
    val labels = week.labels.size == n
    val labelRoom = if (labels) labelPaint.fontSpacing + 2 * scale else 0f
    val top = 2 * scale
    val bottom = track.height - labelRoom
    val slot = w / n
    if (labels) week.labels.forEachIndexed { k, label -> i.drawText(label, slot * k + slot / 2, track.height - labelPaint.descent(), labelPaint) }
    when (chart) {
      is Chart.Bars -> {
        val most = listOfNotNull(week.max, week.goal, week.values.maxOrNull()).maxOrNull()?.takeIf { it > 0 } ?: 1.0
        val barW = min(slot * 0.56f, settings.barMaxDp * scale)
        val radius = min(barW / 2, 4 * scale)
        val today = week.highlight ?: (n - 1)
        week.values.forEachIndexed { k, v ->
          val x = slot * k + (slot - barW) / 2
          // A day with nothing is a stub in the empty tone, so the week keeps its seven places.
          if (v <= 0) t.drawRoundRect(RectF(x, bottom - barW, x + barW, bottom), radius, radius, fill())
          else {
            val y = bottom - ((v / most).toFloat().coerceIn(0f, 1f) * (bottom - top)).coerceAtLeast(barW)
            d.drawRoundRect(RectF(x, y, x + barW, bottom), radius, radius, fill(if (k == today) settings.chartTodayAlpha else settings.chartPastAlpha))
          }
        }
        week.goal?.takeIf { it > 0 }?.let { goal ->
          val y = bottom - (goal / most).toFloat().coerceIn(0f, 1f) * (bottom - top)
          val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; style = Paint.Style.STROKE; strokeWidth = scale; pathEffect = DashPathEffect(floatArrayOf(3 * scale, 3 * scale), 0f) }
          i.drawLine(0f, y, w, y, dash)
        }
      }
      is Chart.Spark -> {
        val lo = week.values.minOrNull() ?: 0.0
        val hi = week.values.maxOrNull() ?: 1.0
        val span = (hi - lo).takeIf { it > 0 } ?: 1.0
        val pad = 3 * scale
        fun y(v: Double) = (bottom - pad - ((v - lo) / span).toFloat() * (bottom - top - 2 * pad))
        val line = Path()
        val area = Path()
        week.values.forEachIndexed { k, v ->
          val x = slot * k + slot / 2
          if (k == 0) { line.moveTo(x, y(v)); area.moveTo(x, bottom); area.lineTo(x, y(v)) } else { line.lineTo(x, y(v)); area.lineTo(x, y(v)) }
        }
        area.lineTo(slot * (n - 1) + slot / 2, bottom); area.close()
        d.drawPath(area, fill(settings.sparkAreaAlpha))
        d.drawPath(line, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2 * scale; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND })
        d.drawCircle(slot * (n - 1) + slot / 2, y(week.values.last()), 3.5f * scale, fill())
      }
      is Chart.Tiles -> {
        val side = min(slot - 4 * scale, bottom - top)
        val radius = side * 0.28f
        val goal = week.goal?.takeIf { it > 0 } ?: 1.0
        week.values.forEachIndexed { k, v ->
          val x = slot * k + (slot - side) / 2
          val box = RectF(x, top, x + side, top + side)
          val done = v >= goal || (week.scores != null && v > 0)
          when {
            !done -> t.drawRoundRect(box, radius, radius, fill())
            week.scores != null -> f.drawRoundRect(box, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = scaleColor(week.scores.getOrElse(k) { 0.5 }).toArgb() })
            else -> d.drawRoundRect(box, radius, radius, fill(settings.chartTodayAlpha))
          }
        }
      }
    }
    return Layers(track = track, ink = ink, fixed = fixed, strong = strong)
  }

  private fun tinted(mask: Bitmap, color: Color): Bitmap {
    val out = Bitmap.createBitmap(mask.width, mask.height, Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(mask, 0f, 0f, Paint().apply { colorFilter = android.graphics.PorterDuffColorFilter(color.toArgb(), android.graphics.PorterDuff.Mode.SRC_IN) })
    return out
  }
}
