package dev.medra.app.ui.render

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.contract.Piece
import dev.medra.app.ui.motion.pressTone
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.monotoneSlopes
import dev.medra.app.ui.motion.nearestIndex
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.rememberCounted
import dev.medra.app.ui.motion.rememberFirstShow
import dev.medra.app.ui.motion.rememberGrown
import dev.medra.app.ui.motion.wipe

private fun minutes(t: String): Int = t.substringBefore(':').toInt() * 60 + t.substringAfter(':').toInt()

/** Figures line up: every digit takes the same width, so a number counting or changing in place does not shift its neighbours. */
private fun TextStyle.figures() = copy(fontFeatureSettings = "tnum")

/** A small line of text in the data's own figures. */
@Composable
private fun DataMeta(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
  Text(text, style = MaterialTheme.typography.labelSmall.figures(), color = color, modifier = modifier)

/** A figure that counts to its value when it first shows and runs from the old figure to the new one when it changes. */
@Composable
private fun Figure(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = Color.Unspecified, weight: FontWeight? = null, align: TextAlign? = null, index: Int = 0) {
  val shown by rememberCounted(text, index)
  Text(shown, modifier, color = color, style = style.figures(), fontWeight = weight, textAlign = align, maxLines = 1)
}

/** Columns for a series. With scores each bar takes a colour on the better-or-worse scale. Each grows from its baseline, one after another. */
@Composable
private fun Columns(values: List<Double>, labels: List<String>?, scores: List<Double>?, max: Double, goal: Double?, marked: Set<Int>, height: Dp, unit: String?, goalLabel: Boolean = false) {
  val colors = MaterialTheme.colorScheme
  val track = colors.surfaceContainer
  val neutral = colors.onSurface.copy(alpha = 0.16f)
  Box(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      values.forEachIndexed { i, v ->
        val grown by rememberGrown(maxOf((v / max).toFloat().coerceIn(0f, 1f), 0.03f), i)
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
          if (scores != null) {
            if (i in marked) Figure(trim(v) + (unit ?: "").trim(), MaterialTheme.typography.labelSmall, Modifier.height(16.dp), weight = FontWeight.SemiBold, index = i)
            else Spacer(Modifier.height(16.dp))
          }
          val base = scores?.getOrNull(i)?.let { scaleColor(it) } ?: if (i in marked) colors.onSurface.copy(alpha = 0.85f) else neutral
          val fill = if (scores != null && i !in marked) base.copy(alpha = 0.6f) else base
          val radius = 12.dp
          Box(
            Modifier.fillMaxWidth().height(height).background(if (scores != null) track else Color.Transparent, RoundedCornerShape(radius)).drawBehind {
              val h = size.height * grown.coerceAtLeast(0f)
              val r = minOf(radius.toPx(), h / 2f)
              drawRoundRect(fill, Offset(0f, size.height - h), Size(size.width, h), CornerRadius(r, r))
            },
          )
          if (labels != null) DataMeta(labels.getOrNull(i) ?: "", color = if (i in marked) colors.onSurface else colors.onSurfaceVariant)
        }
      }
    }
    if (goal != null) {
      val line = colors.onSurface.copy(alpha = 0.35f)
      val at = (goal / max).toFloat().coerceIn(0f, 1f)
      Canvas(Modifier.fillMaxWidth().height(height + 20.dp)) {
        val y = 20.dp.toPx() + height.toPx() * (1f - at)
        drawLine(line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
      }
      if (goalLabel) DataMeta(trim(goal) + (unit ?: "").trim(), Modifier.align(Alignment.TopEnd).offset(y = 20.dp + height * (1f - at) - 16.dp))
    }
  }
}

private fun trim(v: Double) = if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()

@Composable
fun PieceBars(p: Piece.Bars) {
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (p.label != null) DataMeta(p.label)
    Columns(p.values, p.labels, p.scores, p.max ?: p.values.max(), p.goal, setOfNotNull(p.highlight), 112.dp, p.unit, goalLabel = true)
  }
}

@Composable
fun PieceMetric(p: Piece.Metric) {
  Tray {
    DataMeta(p.label)
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      Figure(p.value, MaterialTheme.typography.headlineMedium, weight = FontWeight.SemiBold)
      if (p.unit != null) Text(p.unit, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (p.note != null) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(8.dp).background(scaleColor(p.score ?: 1.0), CircleShape))
        Text(p.note, style = MaterialTheme.typography.bodyMedium.figures(), color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    Box(Modifier.padding(top = 10.dp)) {
      Columns(p.values, p.labels, p.scores ?: List(p.values.size) { 1.0 }, p.max ?: p.values.max(), p.goal, setOfNotNull(p.highlight, p.low), 128.dp, null)
    }
  }
}

/** A series as a smooth line that draws itself from its start; the area under it and the end dot arrive once it has got there. A touch or a drag moves the dot to the nearest point and the figure below follows. */
@Composable
fun PieceLine(p: Piece.Line) {
  val ink = MaterialTheme.colorScheme.onSurface
  val motion = LocalMotion.current
  val first = rememberFirstShow()
  val drawn = remember { Animatable(if (first && !motion.reduced) 0f else 1f) }
  val revealed = remember { Animatable(if (first && !motion.reduced) 0f else 1f) }
  LaunchedEffect(Unit) {
    if (drawn.value < 1f) {
      drawn.animateTo(1f, motion.open())
      revealed.animateTo(1f, motion.wipe())
    }
  }
  // The points follow new data instead of jumping to it.
  val shown = remember { mutableStateOf(p.values.map { it.toFloat() }) }
  LaunchedEffect(p.values) {
    val to = p.values.map { it.toFloat() }
    val from = shown.value
    if (motion.reduced || from.size != to.size) {
      shown.value = to
      return@LaunchedEffect
    }
    Animatable(0f).animateTo(1f, motion.open()) { shown.value = from.zip(to) { a, b -> a + (b - a) * value } }
    shown.value = to
  }
  var scrub by remember { mutableIntStateOf(-1) }
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (p.label != null) DataMeta(p.label)
    Canvas(
      Modifier.fillMaxWidth().height(96.dp)
        .pointerInput(p.values.size) { detectTapGestures(onPress = { scrub = nearestIndex(it.x, size.width.toFloat(), p.values.size); tryAwaitRelease(); scrub = -1 }) }
        .pointerInput(p.values.size) {
          detectHorizontalDragGestures(
            onDragStart = { scrub = nearestIndex(it.x, size.width.toFloat(), p.values.size) },
            onDragEnd = { scrub = -1 },
            onDragCancel = { scrub = -1 },
            onHorizontalDrag = { c, _ -> scrub = nearestIndex(c.position.x, size.width.toFloat(), p.values.size) },
          )
        },
    ) {
      val v = shown.value
      if (v.isEmpty()) return@Canvas
      val lo = v.min(); val hi = v.max(); val span = if (hi - lo == 0f) 1f else hi - lo
      val inset = 4.dp.toPx()
      val xs = FloatArray(v.size) { if (v.size == 1) size.width / 2 else inset + (size.width - 2 * inset) * it / (v.size - 1) }
      val ys = FloatArray(v.size) { if (hi == lo) size.height / 2 else (size.height - 8.dp.toPx()) * (1f - (v[it] - lo) / span) + 4.dp.toPx() }
      val reveal = revealed.value
      val at = if (scrub in v.indices) scrub else v.lastIndex
      if (xs.size > 1) {
        val line = Path().apply {
          moveTo(xs[0], ys[0])
          val m = monotoneSlopes(xs, ys)
          for (i in 0 until xs.size - 1) {
            val dx = (xs[i + 1] - xs[i]) / 3f
            cubicTo(xs[i] + dx, ys[i] + m[i] * dx, xs[i + 1] - dx, ys[i + 1] - m[i + 1] * dx, xs[i + 1], ys[i + 1])
          }
        }
        val area = Path().apply { addPath(line); lineTo(xs.last(), size.height); lineTo(xs.first(), size.height); close() }
        drawPath(area, Brush.verticalGradient(listOf(ink.copy(alpha = 0.12f * reveal), Color.Transparent)))
        val partial = if (drawn.value >= 1f) line else Path().also { dest ->
          val measure = PathMeasure().apply { setPath(line, false) }
          measure.getSegment(0f, measure.length * drawn.value, dest, true)
        }
        drawPath(partial, ink, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
      }
      if (scrub in v.indices) drawLine(ink.copy(alpha = 0.25f), Offset(xs[at], 0f), Offset(xs[at], size.height), strokeWidth = 1.dp.toPx())
      drawCircle(ink.copy(alpha = if (scrub in v.indices) 1f else reveal), 3.dp.toPx(), Offset(xs[at], ys[at]))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      DataMeta(p.labels?.firstOrNull() ?: "")
      val value = p.values.getOrNull(scrub) ?: p.values.last()
      Figure(trim(value) + (p.unit ?: ""), MaterialTheme.typography.labelSmall, weight = FontWeight.SemiBold, color = ink)
      DataMeta(if ((p.labels?.size ?: 0) > 1) p.labels!!.last() else "")
    }
  }
}

/** A ring that sweeps round from the top; its figure counts to its value as it goes. */
@Composable
fun PieceRing(p: Piece.Ring) {
  val colors = MaterialTheme.colorScheme
  val c = scaleColor(p.score ?: p.value)
  val sweep by rememberGrown(p.value.toFloat().coerceIn(0f, 1f))
  Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    Box(Modifier.size(136.dp), contentAlignment = Alignment.Center) {
      Canvas(Modifier.fillMaxSize()) {
        val w = 10.dp.toPx(); val inset = w / 2
        val arcSize = Size(size.width - w, size.height - w)
        drawArc(c.copy(alpha = 0.16f), 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(w))
        if (sweep > 0f) drawArc(c, -90f, 360f * sweep, false, Offset(inset, inset), arcSize, style = Stroke(w, cap = StrokeCap.Round))
      }
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Figure(p.label, MaterialTheme.typography.headlineMedium, weight = FontWeight.SemiBold)
        if (p.sub != null) DataMeta(p.sub, color = colors.onSurfaceVariant)
      }
    }
  }
}

@Composable
fun PieceScale(p: Piece.Scale) {
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Box(Modifier.fillMaxWidth().height(6.dp).background(Brush.horizontalGradient(listOf(scaleColor(0.0), scaleColor(0.33), scaleColor(0.66), scaleColor(1.0))), CircleShape))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { p.labels.forEach { DataMeta(it) } }
  }
}

/** Bars that fill from their start one after another, each with its figure counting beside it. */
@Composable
fun PieceMeter(p: Piece.Meter) {
  Tray {
    var n = 0
    p.rows.forEach { r ->
      Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        DataMeta(r.label)
        r.items.forEach { it ->
          val index = n++
          val grown by rememberGrown((it.value / r.max).toFloat().coerceIn(0f, 1f), index)
          val fill = scaleColor(it.score ?: 1.0)
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DataMeta(it.name, Modifier.width(56.dp))
            Box(
              Modifier.weight(1f).height(12.dp).background(MaterialTheme.colorScheme.surfaceContainer, CircleShape).drawBehind {
                val w = size.width * grown
                if (w > 0f) drawRoundRect(fill, Offset.Zero, Size(w, size.height), CornerRadius(size.height / 2f))
              },
            )
            Figure(it.text, MaterialTheme.typography.bodyMedium, Modifier.width(60.dp), weight = FontWeight.Medium, align = TextAlign.End, index = index)
          }
        }
      }
    }
  }
}

/** Each lane's span grows from where it starts, one lane after another. */
@Composable
fun PieceTimeline(p: Piece.Timeline) {
  val from = minutes(p.from); val to = minutes(p.to)
  Tray {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { DataMeta(p.from); DataMeta(p.to) }
    p.lanes.forEachIndexed { i, l ->
      val a = ((minutes(l.start) - from).toFloat() / (to - from)).coerceIn(0f, 1f)
      val b = ((minutes(l.end) - from).toFloat() / (to - from)).coerceIn(0f, 1f)
      val grown by rememberGrown(1f, i)
      val tone = toneColor(l.tone)
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        DataMeta(l.label)
        Box(
          Modifier.fillMaxWidth().height(8.dp).background(MaterialTheme.colorScheme.surfaceContainer, CircleShape).drawBehind {
            val w = size.width * (b - a) * grown
            if (w > 0f) drawRoundRect(tone, Offset(size.width * a, 0f), Size(w, size.height), CornerRadius(size.height / 2f))
          },
        )
      }
    }
  }
}

@Composable
fun PieceDays(p: Piece.Days) {
  val go = LocalGo.current
  val say = LocalSay.current
  var picked by remember { mutableIntStateOf(p.selected ?: -1) }
  val colors = MaterialTheme.colorScheme
  val max = (p.max ?: p.items.maxOf { it.free }).coerceAtLeast(1)
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    p.items.forEachIndexed { i, d ->
      val on = i == picked
      val tint = if (d.free == 0) colors.surfaceContainer else scaleColor(d.free.toDouble() / max).copy(alpha = 0.26f).compositeOver(colors.surfaceContainer)
      Column(
        Modifier.weight(1f).background(if (on) colors.primary else tint, RoundedCornerShape(14.dp)).pressTone(RoundedCornerShape(14.dp), enabled = d.free > 0) { picked = i; d.to?.let(go) ?: say?.invoke("${d.label} ${d.day}") }.padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Text(d.label, style = MaterialTheme.typography.labelSmall, color = if (on) colors.onPrimary else colors.onSurfaceVariant)
        Text(d.day, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = if (on) colors.onPrimary else colors.onSurface.copy(alpha = if (d.free == 0) 0.35f else 1f))
      }
    }
  }
}

@Composable
fun PieceSlots(p: Piece.Slots) {
  val go = LocalGo.current
  val say = LocalSay.current
  var picked by remember { mutableIntStateOf(p.selected ?: -1) }
  val colors = MaterialTheme.colorScheme
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    p.items.chunked(4).forEachIndexed { row, items ->
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { j, s ->
          val i = row * 4 + j
          val on = i == picked
          Text(
            s.label,
            Modifier.weight(1f).background(if (on) colors.primary else colors.surfaceContainer, RoundedCornerShape(14.dp)).pressTone(RoundedCornerShape(14.dp), enabled = s.taken != true) { picked = i; s.to?.let(go) ?: say?.invoke(s.label) }.padding(vertical = 11.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = if (on) colors.onPrimary else colors.onSurface.copy(alpha = if (s.taken == true) 0.35f else 1f),
            textAlign = TextAlign.Center,
          )
        }
        repeat(4 - items.size) { Box(Modifier.weight(1f)) }
      }
    }
  }
}

@Composable
fun PieceRoute(p: Piece.Route) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    p.hops.forEach { h ->
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(8.dp).background(toneColor(if (h.where == "local") dev.medra.app.contract.Tone.Local else dev.medra.app.contract.Tone.Remote), CircleShape))
        Column(Modifier.weight(1f)) {
          Text(h.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
          DataMeta(h.detail)
        }
        DataMeta(h.where)
      }
    }
  }
}
