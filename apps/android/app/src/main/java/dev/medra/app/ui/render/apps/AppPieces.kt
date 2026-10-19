package dev.medra.app.ui.render.apps

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.contract.Piece
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.rememberCounted
import dev.medra.app.ui.motion.rememberGrown
import dev.medra.app.ui.render.LocalLive
import dev.medra.app.ui.render.LocalSay
import dev.medra.app.ui.render.LocalTap
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rememberPicked
import dev.medra.app.ui.render.scaleColor
import kotlin.math.PI
import kotlin.math.sin

private fun TextStyle.figures() = copy(fontFeatureSettings = "tnum")

// --- Calendar: a month of done days -----------------------------------------------------------------------------------

/**
 * A month as a grid. A day's share fills its tile in one hue, stronger as it is more done; with scores the tile takes its
 * colour on the better-or-worse scale instead. Days that are not due are faint, today is set in a heavier weight, and the
 * tiles come in one after another.
 */
@Composable
fun PieceCalendar(p: Piece.Calendar) {
  val look = LocalAppPieceLook.current
  val colors = MaterialTheme.colorScheme
  val names = p.weekdays ?: listOf("M", "T", "W", "T", "F", "S", "S")
  val off = p.off.orEmpty().toSet()
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (p.label != null) Meta(p.label)
    Row(Modifier.fillMaxWidth()) { names.forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center) } }
    monthCells(p.first, p.values.size).forEach { week ->
      Row(Modifier.fillMaxWidth()) {
        week.forEach { day ->
          Box(Modifier.weight(1f).height(look.daySize + 4.dp), contentAlignment = Alignment.Center) {
            if (day >= 0) {
              val value = p.values[day]
              val grown by rememberGrown(value.toFloat(), day / 3)
              val score = p.scores?.getOrNull(day)
              val ground = if (score != null && value > 0) scaleColor(score).copy(alpha = 0.25f + 0.75f * grown) else colors.onSurface.copy(alpha = 0.12f + 0.68f * grown)
              val isToday = day == p.today
              val ink = if (value >= 0.5 && (score == null)) colors.surface else colors.onSurface
              Box(
                Modifier.size(look.daySize).alpha(if (day in off) look.offAlpha else 1f)
                  .background(if (value > 0) ground else colors.surfaceContainer, CircleShape),
                contentAlignment = Alignment.Center,
              ) {
                Text("${day + 1}", style = MaterialTheme.typography.labelSmall.figures(), fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal, color = if (value > 0) ink else colors.onSurfaceVariant)
              }
            }
          }
        }
      }
    }
  }
}

// --- Tags: pick several -----------------------------------------------------------------------------------------------

@Composable
fun PieceTags(p: Piece.Tags) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val live = LocalLive.current
  var picked by remember(p.picked) { mutableStateOf(p.picked.orEmpty().toSet()) }
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    p.options.forEach { label ->
      val on = label in picked
      val ground by animateColorAsState(if (on) colors.primary else colors.surfaceContainer, motion.press(), label = "tag tone")
      val ink by animateColorAsState(if (on) colors.onPrimary else colors.onSurface, motion.press(), label = "tag ink")
      Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = ink,
        modifier = Modifier.background(ground, CircleShape).pressTone(CircleShape, role = Role.Checkbox) {
          picked = if (on) picked - label else picked + label
          p.id?.let { live?.write(it, "picked", p.options.filter { o -> o in picked }) }
        }.semantics { selected = on }.padding(horizontal = 14.dp, vertical = 8.dp),
      )
    }
  }
}

