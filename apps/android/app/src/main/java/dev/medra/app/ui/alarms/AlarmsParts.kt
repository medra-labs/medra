package dev.medra.app.ui.alarms

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.medra.app.alarm.clockOf
import dev.medra.app.alarm.trackShare
import dev.medra.app.ui.render.lucide
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * The Despertador's own pieces, drawn in Medra's tones (docs/DESIGN.md, docs/mockups/interactions/despertador.html): the
 * clock dial, the night line, the calm switch and day chips (no white fills: on is the raised tone with a hairline), the
 * blocks of the editor and the dashed "add" rows.
 */

/** The agent's light tint: a time the agent set or moved, a norm it used. */
@Composable
fun agentTint(): Color = MaterialTheme.colorScheme.secondary

/** The amber of the light dawning, on the dial: a data colour that says when the light is coming up. */
val Dawn = Color(0xFFE8A13A)

@Composable
fun Icn(name: String, size: Dp = 20.dp, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant, modifier: Modifier = Modifier) {
  lucide(name)?.let { Icon(it, null, modifier.size(size), tint = tint) }
}

/**
 * A clock face at [time] (HH:MM): ticks, the hour and minute hands, and, from [dawnMinutes] before it, the arc of the light
 * coming up, in amber. Named for TalkBack by [description].
 */
@Composable
fun ClockDial(time: String?, size: Dp, description: String, modifier: Modifier = Modifier, dawnMinutes: Int = 0) {
  val ink = MaterialTheme.colorScheme.onSurface
  val tick = MaterialTheme.colorScheme.onSurfaceVariant
  val t = clockOf(time)
  Canvas(modifier.size(size).semantics { contentDescription = description }) {
    val r = this.size.minDimension / 2f
    val c = Offset(r, r)
    drawCircle(tick.copy(alpha = 0.35f), r - 1.dp.toPx(), c, style = Stroke(1.dp.toPx()))
    for (i in 0 until 60) {
      if (i % 5 != 0) continue
      val a = i / 60f * 2 * PI - PI / 2
      val long = i % 15 == 0
      val inner = r - (if (long) 9.dp else 6.dp).toPx()
      val outer = r - 3.dp.toPx()
      drawLine(tick.copy(alpha = if (long) 0.9f else 0.6f), Offset(c.x + cos(a).toFloat() * inner, c.y + sin(a).toFloat() * inner), Offset(c.x + cos(a).toFloat() * outer, c.y + sin(a).toFloat() * outer), 1.2.dp.toPx(), StrokeCap.Round)
    }
    if (t != null) {
      val minutes = t.hour % 12 * 60 + t.minute
      if (dawnMinutes > 0) {
        val start = (minutes - dawnMinutes) / 720f * 360f - 90f
        val inset = 5.dp.toPx()
        drawArc(Dawn, start, dawnMinutes / 720f * 360f, false, Offset(inset, inset), androidx.compose.ui.geometry.Size(2 * (r - inset), 2 * (r - inset)), style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
      }
      val hourA = minutes / 720.0 * 2 * PI - PI / 2
      val minA = t.minute / 60.0 * 2 * PI - PI / 2
      drawLine(ink, c, Offset(c.x + cos(hourA).toFloat() * r * 0.5f, c.y + sin(hourA).toFloat() * r * 0.5f), 2.6.dp.toPx(), StrokeCap.Round)
      drawLine(ink, c, Offset(c.x + cos(minA).toFloat() * r * 0.78f, c.y + sin(minA).toFloat() * r * 0.78f), 1.8.dp.toPx(), StrokeCap.Round)
      drawCircle(ink, 2.dp.toPx(), c)
    }
  }
}

/**
 * The night: a track from [fromEpoch] to [toEpoch] with the sleep it leaves between now and the next ring, a dot for now
 * and one for the ring (lavender when the agent set it), and the hours under it every [tickHours].
 */
@Composable
fun NightTrack(fromEpoch: Long, toEpoch: Long, nowEpoch: Long, ringEpoch: Long, agent: Boolean, ticks: List<Pair<Long, String>>, modifier: Modifier = Modifier) {
  val base = MaterialTheme.colorScheme.surface
  val ring = MaterialTheme.colorScheme.onSurfaceVariant
  val lav = agentTint()
  val bg = MaterialTheme.colorScheme.background
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  Column(modifier.fillMaxWidth()) {
    Canvas(Modifier.fillMaxWidth().height(22.dp)) {
      val y = this.size.height / 2f
      val w = this.size.width
      val stroke = 4.dp.toPx()
      drawLine(base, Offset(0f, y), Offset(w, y), stroke, StrokeCap.Round)
      val a = trackShare(fromEpoch, toEpoch, nowEpoch) * w
      val b = trackShare(fromEpoch, toEpoch, ringEpoch) * w
      if (b > a) drawLine(Brush.horizontalGradient(listOf(Color(0xFF2C3346), Color(0xFF59627A)), a, b), Offset(a, y), Offset(b, y), stroke, StrokeCap.Round)
      val dot = 6.dp.toPx()
      drawCircle(bg, dot, Offset(a, y))
      drawCircle(ring, dot, Offset(a, y), style = Stroke(2.dp.toPx()))
      drawCircle(if (agent) lav else bg, dot, Offset(b, y))
      drawCircle(if (agent) lav else ring, dot, Offset(b, y), style = Stroke(2.dp.toPx()))
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(16.dp)) {
      val w = maxWidth
      ticks.forEach { (epoch, label) ->
        val x = w * trackShare(fromEpoch, toEpoch, epoch)
        Text(label, Modifier.offset(x = (x - 16.dp).coerceIn(0.dp, w - 32.dp)).width(32.dp), style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp), color = muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
      }
    }
  }
}

/**
 * A switch in calm tones (docs/DESIGN.md: no white fills): on is a grey track with an ink thumb at the end, off a hairline
 * outline with a small grey thumb. The whole row usually toggles it; it says its state for TalkBack.
 */
@Composable
fun CalmSwitch(checked: Boolean, onChange: (Boolean) -> Unit, description: String, modifier: Modifier = Modifier) {
  val track = Color(0xFF4A4F5A)
  val ink = MaterialTheme.colorScheme.onSurface
  Box(
    modifier
      .size(width = 44.dp, height = 26.dp)
      .clip(CircleShape)
      .then(if (checked) Modifier.background(track) else Modifier.border(1.5.dp, track, CircleShape))
      .clickable(role = Role.Switch) { onChange(!checked) }
      .semantics { contentDescription = description; stateDescription = if (checked) "on" else "off" },
  ) {
    Box(
      Modifier.align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
        .padding(horizontal = if (checked) 3.dp else 5.dp)
        .size(if (checked) 20.dp else 16.dp)
        .clip(CircleShape)
        .background(if (checked) ink else Color(0xFF6B707A)),
    )
  }
}

/** The days 1..7 as round chips; on is the raised tone with a hairline, never a white fill. */
@Composable
fun DayChips(days: List<Int>, letters: List<String>, names: List<String>, onToggle: (Int) -> Unit, modifier: Modifier = Modifier) {
  Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    (1..7).forEach { d ->
      val on = d in days
      Box(
        Modifier.size(40.dp).clip(CircleShape)
          .then(if (on) Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape) else Modifier)
          .clickable(role = Role.Checkbox) { onToggle(d) }
          .semantics { selected = on; contentDescription = names.getOrElse(d - 1) { "" } },
        contentAlignment = Alignment.Center,
      ) {
        Text(letters.getOrElse(d - 1) { "" }, style = MaterialTheme.typography.bodyMedium, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}

/** The days as letters on one line, the ones it rings on in ink and bold. */
@Composable
fun DayLetters(days: List<Int>, letters: List<String>, modifier: Modifier = Modifier) {
  Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    if (days.isEmpty()) return@Row
    (1..7).filter { it in days }.forEach { d ->
      Text(letters.getOrElse(d - 1) { "" }, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    }
  }
}

/** A tone block: the surface with its corner, padded as the mockup's cards. */
@Composable
fun Block(modifier: Modifier = Modifier, corner: Dp = 18.dp, padding: Dp = 14.dp, content: @Composable () -> Unit) {
  Column(modifier.fillMaxWidth().clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.surface).padding(horizontal = padding, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

/** A dashed row that adds something: "Añadir hora", "Añadir algo al sonar". */
@Composable
fun AddRow(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val line = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
  Row(
    modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp))
      .drawDashed(line)
      .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icn("plus", 18.dp, MaterialTheme.colorScheme.onSurfaceVariant)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

private fun Modifier.drawDashed(color: Color): Modifier =
  this.then(
    Modifier.drawBehind {
      drawRoundRect(color, cornerRadius = androidx.compose.ui.geometry.CornerRadius(16.dp.toPx()), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))))
    },
  )

/** A time, struck through: where the agent's time started from. */
@Composable
fun Was(time: String, modifier: Modifier = Modifier) {
  Text(time, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textDecoration = TextDecoration.LineThrough)
}

/** A small bullet: muted, or lavender for the norm the agent used today. */
@Composable
fun Bullet(used: Boolean) {
  Box(Modifier.padding(top = 8.dp).size(4.dp).clip(CircleShape).background(if (used) agentTint() else MaterialTheme.colorScheme.onSurfaceVariant))
}

/** Dims what is off. */
fun Modifier.dimmed(off: Boolean): Modifier = if (off) this.alpha(0.45f) else this
