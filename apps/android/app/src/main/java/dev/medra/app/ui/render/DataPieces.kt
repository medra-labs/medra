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

private fun minutes(t: String): Int = t.substringBefore(':').toInt() * 60 + t.substringAfter(':').toInt()

/** Columns for a series. With scores each bar takes a colour on the better-or-worse scale. */
@Composable
private fun Columns(values: List<Double>, labels: List<String>?, scores: List<Double>?, max: Double, goal: Double?, marked: Set<Int>, height: Dp, unit: String?) {
  val colors = MaterialTheme.colorScheme
  val track = colors.surfaceContainer
  val neutral = colors.onSurface.copy(alpha = 0.16f)
  Box(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      values.forEachIndexed { i, v ->
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
          if (scores != null) Text(if (i in marked) trim(v) + (unit ?: "").trim() else "", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.height(16.dp))
          Box(Modifier.fillMaxWidth().height(height).background(if (scores != null) track else Color.Transparent, RoundedCornerShape(12.dp)), contentAlignment = Alignment.BottomCenter) {
            val fill = (v / max).toFloat().coerceIn(0f, 1f)
            val base = scores?.getOrNull(i)?.let { scaleColor(it) } ?: if (i in marked) colors.onSurface.copy(alpha = 0.85f) else neutral
            Box(Modifier.fillMaxWidth().fillMaxHeight(maxOf(fill, 0.03f)).background(if (scores != null && i !in marked) base.copy(alpha = 0.6f) else base, RoundedCornerShape(12.dp)))
          }
          if (labels != null) Text(labels.getOrNull(i) ?: "", style = MaterialTheme.typography.labelSmall, color = if (i in marked) colors.onSurface else colors.onSurfaceVariant)
        }
      }
    }
    if (goal != null) {
      val line = colors.onSurface.copy(alpha = 0.35f)
      Canvas(Modifier.fillMaxWidth().height(height + 20.dp)) {
        val y = 20.dp.toPx() + height.toPx() * (1f - (goal / max).toFloat().coerceIn(0f, 1f))
        drawLine(line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
      }
    }
  }
}

private fun trim(v: Double) = if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()

@Composable
fun PieceBars(p: Piece.Bars) {
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (p.label != null) Meta(p.label)
    Columns(p.values, p.labels, p.scores, p.max ?: p.values.max(), p.goal, setOfNotNull(p.highlight), 112.dp, p.unit)
  }
}

@Composable
fun PieceMetric(p: Piece.Metric) {
  Tray {
    Meta(p.label)
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(p.value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
      if (p.unit != null) Text(p.unit, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (p.note != null) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(8.dp).background(scaleColor(p.score ?: 1.0), CircleShape))
        Text(p.note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    Box(Modifier.padding(top = 10.dp)) {
      Columns(p.values, p.labels, p.scores ?: List(p.values.size) { 1.0 }, p.max ?: p.values.max(), p.goal, setOfNotNull(p.highlight, p.low), 128.dp, null)
    }
  }
}

@Composable
fun PieceLine(p: Piece.Line) {
  val colors = MaterialTheme.colorScheme
  val ink = colors.onSurface
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (p.label != null) Meta(p.label)
    Canvas(Modifier.fillMaxWidth().height(96.dp)) {
      val lo = p.values.min(); val hi = p.values.max(); val span = if (hi - lo == 0.0) 1.0 else hi - lo
      val pts = p.values.mapIndexed { i, v -> Offset(size.width * i / (p.values.size - 1), (size.height - 8.dp.toPx()) * (1f - ((v - lo) / span).toFloat()) + 4.dp.toPx()) }
      val line = Path().apply { pts.forEachIndexed { i, o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }
      val area = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
      drawPath(area, Brush.verticalGradient(listOf(ink.copy(alpha = 0.12f), Color.Transparent)))
      drawPath(line, ink, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    if (p.labels != null && p.labels.size == 2) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      Meta(p.labels[0]); Meta(p.labels[1] + (p.unit ?: ""))
    }
  }
}

@Composable
fun PieceRing(p: Piece.Ring) {
  val colors = MaterialTheme.colorScheme
  val c = scaleColor(p.score ?: p.value)
  Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    Box(Modifier.size(136.dp), contentAlignment = Alignment.Center) {
      Canvas(Modifier.fillMaxSize()) {
        val w = 10.dp.toPx(); val inset = w / 2
        val arcSize = Size(size.width - w, size.height - w)
        drawArc(c.copy(alpha = 0.16f), 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(w))
        drawArc(c, -90f, 360f * p.value.toFloat().coerceIn(0f, 1f), false, Offset(inset, inset), arcSize, style = Stroke(w, cap = StrokeCap.Round))
      }
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(p.label, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        if (p.sub != null) Meta(p.sub, color = colors.onSurfaceVariant)
      }
    }
  }
}

@Composable
fun PieceScale(p: Piece.Scale) {
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Box(Modifier.fillMaxWidth().height(6.dp).background(Brush.horizontalGradient(listOf(scaleColor(0.0), scaleColor(0.33), scaleColor(0.66), scaleColor(1.0))), CircleShape))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { p.labels.forEach { Meta(it) } }
  }
}

@Composable
fun PieceMeter(p: Piece.Meter) {
  Tray {
    p.rows.forEach { r ->
      Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        Meta(r.label)
        r.items.forEach { it ->
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Meta(it.name, Modifier.width(56.dp))
            Box(Modifier.weight(1f).height(12.dp).background(MaterialTheme.colorScheme.surfaceContainer, CircleShape)) {
              Box(Modifier.fillMaxWidth((it.value / r.max).toFloat().coerceIn(0f, 1f)).fillMaxHeight().background(scaleColor(it.score ?: 1.0), CircleShape))
            }
            Text(it.text, Modifier.width(60.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, textAlign = TextAlign.End)
          }
        }
      }
    }
  }
}

@Composable
fun PieceTimeline(p: Piece.Timeline) {
  val from = minutes(p.from); val to = minutes(p.to)
  Tray {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Meta(p.from); Meta(p.to) }
    p.lanes.forEach { l ->
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Meta(l.label)
        BoxWithConstraints(Modifier.fillMaxWidth().height(8.dp).background(MaterialTheme.colorScheme.surfaceContainer, CircleShape)) {
          val a = ((minutes(l.start) - from).toFloat() / (to - from)).coerceIn(0f, 1f)
          val b = ((minutes(l.end) - from).toFloat() / (to - from)).coerceIn(0f, 1f)
          Box(Modifier.offset(x = maxWidth * a).width(maxWidth * (b - a)).fillMaxHeight().background(toneColor(l.tone), CircleShape))
        }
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
        Column {
          Text(h.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
          Meta(h.detail)
        }
      }
    }
  }
}
