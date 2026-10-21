package dev.medra.app.ui.render

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.medra.app.R
import dev.medra.app.contract.Emphasis
import dev.medra.app.contract.Piece
import dev.medra.app.contract.StatVariant

/** What a stat takes from the stats drawn beside it in a group (statGroup): one look and one sparkline scale. */
val LocalStatShared = compositionLocalOf<StatShared?> { null }

/** True for a stat set beside others in a row of equal height: its bar or sparkline sits at the foot, so they line up. */
val LocalStatInRow = compositionLocalOf { false }

private fun TextStyle.figures() = copy(fontFeatureSettings = "tnum")

/**
 * A stat: the figure is the largest thing, in even figures; the change says what it is compared with, coloured by `better`;
 * a goal makes it a bullet bar (the measure in the colour of where it ends and a mark at the goal, with nothing behind
 * them), a share of a whole a ring, and a history a sparkline (statMeasure). Emphasis puts it on a tile, size scales it.
 */
@Composable
fun PieceStat(p: Piece.Stat) {
  val look = pieceLook(p)
  val v = LocalVariantLook.current
  val shared = LocalStatShared.current
  val m = remember(p, shared) { statMeasure(p, shared) }
  val ink = inks(look.emphasis)
  val valueSize = v.statValue[look.size]
  val valueDp = with(LocalDensity.current) { valueSize.toDp() }
  val unit = valueUnit(p.value)
  val boxed = look.emphasis != Emphasis.Ghost
  val inRow = LocalStatInRow.current
  Column(
    (if (inRow) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
      .then(if (boxed) Modifier.background(ink.ground, RoundedCornerShape(v.tileRadius)).padding(horizontal = 16.dp, vertical = 14.dp) else Modifier),
  ) {
    Meta(p.label, color = ink.muted)
    if (m.variant == StatVariant.Ring) StatRing(p.value, m, valueDp, valueSize.value, ink)
    else Text(p.value, style = MaterialTheme.typography.headlineMedium.figures().copy(fontSize = valueSize, lineHeight = 1.1.em, letterSpacing = (-0.02).em), fontWeight = FontWeight.SemiBold, color = ink.fg)
    if (p.delta != null) {
      // One text, so it wraps as words do and a row of stats can measure its height.
      val change = buildAnnotatedString {
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = m.deltaScore?.let(::scaleColor) ?: ink.fg2)) { append(p.delta) }
        if (p.vs != null) withStyle(SpanStyle(color = ink.muted)) { append("  ${p.vs}") }
      }
      Text(change, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall.figures().copy(fontSize = 13.sp))
    }
    when {
      m.variant == StatVariant.Bar -> {
        if (inRow) Spacer(Modifier.weight(1f))
        Bullet(m, stringResource(R.string.figure_goal, writeWithUnit(p.goal!!, unit, p.value)), ink)
      }
      m.variant == StatVariant.Ring && p.goal != null -> Meta(stringResource(R.string.figure_goal, writeWithUnit(p.goal, unit, p.value)), color = ink.muted)
      m.variant == StatVariant.Trend -> {
        if (inRow) Spacer(Modifier.weight(1f))
        Spark(p.label, m.trend!!, unit, p.value, valueDp, ink)
      }
    }
    if (p.note != null) Meta(p.note, color = ink.muted)
  }
}

/** The bullet bar: the measure as a coloured line in the colour of where it ends, a mark at the goal, and the goal under it. */
@Composable
private fun Bullet(m: StatMeasure, goalText: String, ink: Inks) {
  val v = LocalVariantLook.current
  val fill = scaleColor(m.score!!)
  Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp)) {
    Canvas(Modifier.fillMaxWidth().height(v.bulletHeight)) {
      val thick = v.bulletMeasure.toPx()
      val top = (size.height - thick) / 2
      val w = (size.width * m.share!!.toFloat()).coerceAtLeast(thick)
      drawRoundRect(fill, Offset(0f, top), Size(w, thick), CornerRadius(thick / 2))
      val mark = v.goalMark.toPx()
      val x = size.width * m.goalAt!!.toFloat()
      drawRoundRect(ink.fg, Offset(x - mark / 2, 1.dp.toPx()), Size(mark, size.height - 2.dp.toPx()), CornerRadius(mark / 2))
    }
    // The goal's words sit centred under its mark, kept inside the bar's width.
    Meta(goalText, Modifier.fillMaxWidth().atFraction(m.goalAt!!.toFloat()), color = ink.muted)
  }
}

/** Places a child centred on [fraction] of the width it is given, and inside it. */
private fun Modifier.atFraction(fraction: Float) = layout { measurable, constraints ->
  val placeable = measurable.measure(constraints.copy(minWidth = 0))
  val width = if (constraints.hasBoundedWidth) constraints.maxWidth else placeable.width
  layout(width, placeable.height) {
    val x = (width * fraction - placeable.width / 2f).toInt().coerceIn(0, (width - placeable.width).coerceAtLeast(0))
    placeable.place(x, 0)
  }
}

/** A share of a whole: a ring round the figure, its goal a short tick across it. */
@Composable
private fun StatRing(value: String, m: StatMeasure, valueDp: androidx.compose.ui.unit.Dp, valueSp: Float, ink: Inks) {
  val v = LocalVariantLook.current
  val fill = m.score?.let(::scaleColor) ?: dataColor()
  Box(Modifier.padding(top = 6.dp, bottom = 4.dp).size(valueDp * v.statRing), contentAlignment = Alignment.Center) {
    Canvas(Modifier.fillMaxSize()) {
      // The ring is drawn in a 120 box as on the web: radius 48, a stroke of 10.
      val unit = size.minDimension / 120f
      val stroke = 10f * unit
      val r = 48f * unit
      val topLeft = Offset(center.x - r, center.y - r)
      drawCircle(ink.raised, r, center, style = Stroke(stroke))
      drawArc(fill, -90f, 360f * m.share!!.toFloat(), false, topLeft, Size(2 * r, 2 * r), style = Stroke(stroke, cap = StrokeCap.Round))
      m.goalAt?.let { at ->
        val a = (at * 2 * Math.PI - Math.PI / 2).toFloat()
        val c = Math.cos(a.toDouble()).toFloat()
        val s = Math.sin(a.toDouble()).toFloat()
        drawLine(ink.fg, Offset(center.x + 40 * unit * c, center.y + 40 * unit * s), Offset(center.x + 56 * unit * c, center.y + 56 * unit * s), 2.5f * unit, StrokeCap.Round)
      }
    }
    Text(value, style = MaterialTheme.typography.headlineMedium.figures().copy(fontSize = (valueSp * 0.8f).sp, letterSpacing = (-0.02).em), fontWeight = FontWeight.SemiBold, color = ink.fg)
  }
}

/** What a sparkline shows, for people who cannot see it: its direction, where it went from and to, its extremes, and where its axis starts when not at zero. */
@Composable
fun trendDescription(label: String, t: StatTrend, unit: String, like: String, goal: String? = null): String {
  val direction = stringResource(when (t.direction) { Direction.Up -> R.string.trend_up; Direction.Down -> R.string.trend_down; Direction.Steady -> R.string.trend_steady })
  val w = { n: Double -> writeWithUnit(n, unit, like) }
  val parts = mutableListOf(stringResource(R.string.trend_described, label, direction, w(t.first), w(t.last), w(t.min), w(t.max)))
  if (goal != null) parts += goal
  if (!t.scale.zero) parts += stringResource(R.string.axis_from, w(t.scale.lo))
  return parts.joinToString(", ")
}

/** A history as a sparkline in the data hue on its scale, its last point in the colour of the direction read with `better`. */
@Composable
private fun Spark(label: String, t: StatTrend, unit: String, like: String, valueDp: androidx.compose.ui.unit.Dp, ink: Inks) {
  val v = LocalVariantLook.current
  val hue = dataColor()
  val dot = t.score?.let(::scaleColor) ?: hue
  val description = trendDescription(label, t, unit, like)
  Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Canvas(Modifier.fillMaxWidth().height(valueDp * v.statSpark).semantics { contentDescription = description }) {
      // In a 100 × 30 box as on the web: the line runs from 28 (its lowest) up to 2.
      val y = { p: Double -> size.height * (28f - p.toFloat() * 26f) / 30f }
      val x = { i: Int -> size.width * i / maxOf(1, t.points.size - 1) }
      if (t.scale.zero && t.scale.lo == 0.0) drawLine(ink.raised, Offset(0f, size.height * 28f / 30f), Offset(size.width, size.height * 28f / 30f), 1.dp.toPx())
      val path = Path().apply { t.points.forEachIndexed { i, p -> if (i == 0) moveTo(x(i), y(p)) else lineTo(x(i), y(p)) } }
      drawPath(path, hue, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
      drawCircle(dot, v.sparkDot.toPx() / 2, Offset(x(t.points.lastIndex), y(t.points.last())))
    }
    if (!t.scale.zero) Meta(stringResource(R.string.axis_from, writeWithUnit(t.scale.lo, unit, like)), color = ink.muted)
  }
}
