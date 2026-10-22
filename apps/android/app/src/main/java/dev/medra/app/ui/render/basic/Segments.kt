package dev.medra.app.ui.render.basic

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.alpha
import dev.medra.app.ui.motion.open
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.render.AsksGlyph
import dev.medra.app.ui.render.Tap
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.wipe
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** The shape of the sliding mark: a pill filling the chosen option inside a tray, or a line under it. */
enum class SegmentStyle { Pill, Underline }

/**
 * Options in a row where one is chosen, and the mark of the choice is one shape that slides to the new option on the
 * wipe's time and the one ease, taking its width on the way (elastic-ui's tabs). It is placed without moving the first time.
 */
@Composable
fun Segments(options: List<String>, picked: Int, style: SegmentStyle, enabled: (Int) -> Boolean = { true }, steppedBack: (Int) -> Boolean = { false }, asks: (Int) -> Boolean = { false }, onPick: (Int) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val look = LocalBasicLook.current
  val lefts = remember(options.size) { mutableStateListOf<Float>().apply { repeat(options.size) { add(0f) } } }
  val widths = remember(options.size) { mutableStateListOf<Float>().apply { repeat(options.size) { add(0f) } } }
  val left = remember { Animatable(0f) }
  val width = remember { Animatable(0f) }
  var placed by remember { mutableStateOf(false) }
  val targetLeft = lefts.getOrElse(picked) { 0f }
  val targetWidth = widths.getOrElse(picked) { 0f }
  LaunchedEffect(picked, targetLeft, targetWidth) {
    if (targetWidth <= 0f) return@LaunchedEffect
    if (!placed) {
      left.snapTo(targetLeft)
      width.snapTo(targetWidth)
      placed = true
    } else coroutineScope {
      launch { left.animateTo(targetLeft, motion.wipe()) }
      launch { width.animateTo(targetWidth, motion.wipe()) }
    }
  }
  val pill = style == SegmentStyle.Pill
  val mark = if (pill) colors.primary else colors.onSurface
  val frame = if (pill) Modifier.background(colors.surfaceContainer, CircleShape).padding(3.dp) else Modifier.horizontalScroll(rememberScrollState())
  Row(
    frame.drawBehind {
      if (!placed) return@drawBehind
      if (pill) drawRoundRect(mark, Offset(left.value, 0f), Size(width.value, size.height), CornerRadius(size.height / 2f))
      else {
        val line = look.tabLine.toPx()
        drawRect(mark, Offset(left.value, size.height - line), Size(width.value, line))
      }
    },
    horizontalArrangement = Arrangement.spacedBy(if (pill) 0.dp else 18.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    options.forEachIndexed { i, label ->
      val on = i == picked
      val ink by animateColorAsState(
        when {
          on && pill -> colors.onPrimary
          on -> colors.onSurface
          else -> colors.onSurfaceVariant
        },
        motion.press(),
        label = "segment ink",
      )
      val back by animateFloatAsState(if (steppedBack(i)) look.steppedBackAlpha else 1f, motion.open(), label = "steps back")
      Box(
        Modifier.alpha(back).onGloballyPositioned {
          lefts[i] = it.positionInParent().x
          widths[i] = it.size.width.toFloat()
        }.pressTone(if (pill) CircleShape else RectangleShape, enabled = enabled(i), role = Role.Tab) { onPick(i) }
          .padding(horizontal = if (pill) 14.dp else 0.dp, vertical = if (pill) 7.dp else 9.dp),
      ) {
        // An option that asks the agent carries the send arrow beside its words (ui/render/Taps.kt).
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(label, style = MaterialTheme.typography.labelLarge, color = ink)
          AsksGlyph(if (asks(i)) Tap.Asks else Tap.None, ink)
        }
      }
    }
  }
}
