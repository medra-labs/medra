package dev.medra.app.ui.render.rich

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.medra.app.contract.Piece
import dev.medra.app.contract.Scene
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.scaleColor

/** The alpha factor of a falling drop at [phase] (0 to 1 over its fall): it fades in, holds and fades out, as in the web demo. */
internal fun dropAlpha(phase: Float): Float = when {
  phase < 0.15f -> phase / 0.15f
  phase > 0.85f -> (1f - phase) / 0.15f
  else -> 1f
}.coerceIn(0f, 1f)

/** A drop's own phase: the shared turn at [turn] pushed on by its [delay] share of a turn, wrapped. */
internal fun dropPhase(turn: Float, delay: Float): Float = ((turn + delay) % 1f + 1f) % 1f

private val RainX = floatArrayOf(.78f, .84f, .89f, .93f, .96f, .99f)
private val RainDelay = floatArrayOf(0f, .37f, .12f, .62f, .25f, .5f)
private val Stars = listOf(Triple(.93f, .20f, 1.5f), Triple(.96f, .54f, 1f), Triple(.90f, .80f, 1f), Triple(.88f, .10f, 1.5f))

/** The title piece. A rain or night scene is a hint inside it, a few faint drops or stars on the surface tone, and nothing else changes. */
@Composable
fun RichHero(p: Piece.Hero) {
  val colors = MaterialTheme.colorScheme
  val look = LocalRichLook.current
  val motion = LocalMotion.current
  val scene = p.scene
  val turn = if (scene == Scene.Rain && !motion.reduced) rememberInfiniteTransition(label = "rain").animateFloat(0f, 1f, infiniteRepeatable(tween(look.rainMillis, easing = LinearEasing), RepeatMode.Restart), label = "turn").value else 0f
  val shape = RoundedCornerShape(20.dp)
  val frame = if (scene != null) Modifier.clip(shape).background(colors.surfaceVariant).padding(16.dp) else Modifier.padding(vertical = 4.dp)
  Row(
    Modifier.fillMaxWidth().then(frame).drawBehind {
      if (scene == Scene.Rain) RainX.forEachIndexed { i, x ->
        val phase = dropPhase(turn, RainDelay[i])
        drawLine(colors.onSurface.copy(alpha = look.sceneAlpha * dropAlpha(phase)), Offset(size.width * x, -10.dp.toPx() + phase * 130.dp.toPx()), Offset(size.width * x, -4.dp.toPx() + phase * 130.dp.toPx()), 1.5.dp.toPx(), StrokeCap.Round)
      }
      if (scene == Scene.Night) Stars.forEach { (x, y, r) -> drawCircle(colors.onSurface.copy(alpha = look.starAlpha), r.dp.toPx(), Offset(size.width * x, size.height * y)) }
    },
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Box(Modifier.size(56.dp).background(colors.surfaceContainer, CircleShape), contentAlignment = Alignment.Center) { lucide(p.icon)?.let { Icon(it, null, Modifier.size(28.dp)) } }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(p.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
      if (p.text != null) Text(p.text, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
  }
}

/** Columns side by side. No tray: the best value of a row sits on a raised pill and is set in a heavier weight. */
@Composable
fun RichCompare(p: Piece.Compare) {
  val colors = MaterialTheme.colorScheme
  val small = MaterialTheme.typography.bodySmall
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      p.columns.forEach { Text(it, Modifier.weight(1f).padding(horizontal = 8.dp), style = small, fontWeight = FontWeight.SemiBold) }
    }
    // The label sits above its values, so a cell has the full width of its column and not what a label leaves.
    p.rows.forEach { r ->
      Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Meta(r.label, Modifier.padding(horizontal = 8.dp))
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          r.values.forEachIndexed { i, v ->
            val best = r.best == i
            Text(v, Modifier.weight(1f).fillMaxHeight().then(if (best) Modifier.background(colors.surfaceContainer, RoundedCornerShape(10.dp)) else Modifier).padding(horizontal = 8.dp, vertical = 6.dp), style = small, fontWeight = if (best) FontWeight.SemiBold else FontWeight.Normal)
          }
        }
      }
    }
  }
}

/** A score as a ring that sweeps round to its value when it arrives, on the open time; the track is the same colour, faint. */
@Composable
fun RichRing(p: Piece.Ring) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val c = scaleColor(p.score ?: p.value)
  val target = p.value.toFloat().coerceIn(0f, 1f)
  val sweep = remember { Animatable(if (motion.reduced) target else 0f) }
  LaunchedEffect(target) { sweep.animateTo(target, motion.open()) }
  Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    Box(Modifier.size(136.dp), contentAlignment = Alignment.Center) {
      Canvas(Modifier.fillMaxSize()) {
        val w = 10.dp.toPx()
        val arc = Size(size.width - w, size.height - w)
        drawArc(c.copy(alpha = 0.16f).compositeOver(colors.surfaceContainer), 0f, 360f, false, Offset(w / 2, w / 2), arc, style = Stroke(w))
        drawArc(c, -90f, 360f * sweep.value, false, Offset(w / 2, w / 2), arc, style = Stroke(w, cap = StrokeCap.Round))
      }
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(p.label, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        if (p.sub != null) Meta(p.sub)
      }
    }
  }
}
