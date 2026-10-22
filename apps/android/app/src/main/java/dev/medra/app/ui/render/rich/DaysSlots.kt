package dev.medra.app.ui.render.rich

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dev.medra.app.contract.Piece
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.AsksGlyph
import dev.medra.app.ui.render.LocalGo
import dev.medra.app.ui.render.TapKind
import dev.medra.app.ui.render.isBound
import dev.medra.app.ui.render.tapOf
import dev.medra.app.ui.render.LocalSay
import dev.medra.app.ui.render.rememberPicked
import dev.medra.app.ui.render.ChoiceLook
import dev.medra.app.ui.render.chosenIndex
import dev.medra.app.ui.render.optionsGroup
import dev.medra.app.ui.render.rememberPress
import dev.medra.app.ui.render.stepsBack
import dev.medra.app.ui.render.basic.LocalBasicLook
import dev.medra.app.ui.render.scaleColor

private val Cell = RoundedCornerShape(14.dp)

/** Days with room left. A day with none is still in the row, dimmed and struck through, and cannot be picked. */
@Composable
fun RichDays(p: Piece.Days) {
  val go = LocalGo.current
  val say = LocalSay.current
  val look = LocalRichLook.current
  val motion = LocalMotion.current
  val pick = rememberPicked(p.id, p.selected, -1)
  val says = p.items.map { "${it.label} ${it.day}" }
  val group = remember(says) { optionsGroup(says) }
  val chosen = chosenIndex(group, says)
  val press = rememberPress()
  val back = LocalBasicLook.current.steppedBackAlpha
  val picked = chosen ?: pick.index
  val colors = MaterialTheme.colorScheme
  val max = (p.max ?: p.items.maxOf { it.free }).coerceAtLeast(1)
  val bound = isBound(p.id, "selected")
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    p.items.forEachIndexed { i, d ->
      val taken = d.free == 0
      val on = i == picked
      val free = scaleColor(d.free.toDouble() / max).copy(alpha = 0.26f).compositeOver(colors.surfaceContainer)
      val fill by animateColorAsState(if (on) colors.primary else if (taken) colors.surfaceContainer else free, motion.press(), label = "day")
      val ink = if (on) colors.onPrimary else colors.onSurface
      Column(
        Modifier.weight(1f).stepsBack(if (chosen != null && i != chosen && !taken) ChoiceLook.SteppedBack else ChoiceLook.Plain, back).background(fill, Cell)
          .pressTone(Cell, enabled = !taken) { if (!pick.bind(i)) { pick.set(i); d.to?.let(go) ?: say?.let { s -> press(group, says[i]) { s(says[i]) } } } }.padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        val dim = if (taken) look.takenAlpha else 1f
        Text(d.label, style = MaterialTheme.typography.labelSmall, color = (if (on) colors.onPrimary else colors.onSurfaceVariant).copy(alpha = dim))
        Text(d.day, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = ink.copy(alpha = dim), textDecoration = if (taken) TextDecoration.LineThrough else null)
        // A day that asks the agent carries the send arrow under its number (ui/render/Taps.kt).
        if (!taken) AsksGlyph(tapOf(TapKind.Day, d.to, bound, chat = say != null), ink, Modifier.padding(top = 2.dp))
      }
    }
  }
}

/** Times of a day, four to a row. A taken time stays where it is, dimmed and struck through; the pick changes tone on the press time. */
@Composable
fun RichSlots(p: Piece.Slots) {
  val go = LocalGo.current
  val say = LocalSay.current
  val look = LocalRichLook.current
  val motion = LocalMotion.current
  val pick = rememberPicked(p.id, p.selected, -1)
  val labels = p.items.map { it.label }
  val group = remember(labels) { optionsGroup(labels) }
  val chosen = chosenIndex(group, labels)
  val press = rememberPress()
  val back = LocalBasicLook.current.steppedBackAlpha
  val picked = chosen ?: pick.index
  val colors = MaterialTheme.colorScheme
  val bound = isBound(p.id, "selected")
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    p.items.chunked(4).forEachIndexed { row, items ->
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { j, s ->
          val i = row * 4 + j
          val taken = s.taken == true
          val on = i == picked
          val fill by animateColorAsState(if (on) colors.primary else colors.surfaceContainer, motion.press(), label = "slot")
          val ink = (if (on) colors.onPrimary else colors.onSurface).copy(alpha = if (taken) look.takenAlpha else 1f)
          Row(
            Modifier.weight(1f).stepsBack(if (chosen != null && i != chosen && !taken) ChoiceLook.SteppedBack else ChoiceLook.Plain, back).background(fill, Cell)
              .pressTone(Cell, enabled = !taken) { if (!pick.bind(i)) { pick.set(i); s.to?.let(go) ?: say?.let { tell -> press(group, s.label) { tell(s.label) } } } }.padding(vertical = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(s.label, style = MaterialTheme.typography.bodyMedium, color = ink, textAlign = TextAlign.Center, textDecoration = if (taken) TextDecoration.LineThrough else null)
            if (!taken) AsksGlyph(tapOf(TapKind.Slot, s.to, bound, chat = say != null), ink)
          }
        }
        repeat(4 - items.size) { Box(Modifier.weight(1f)) }
      }
    }
  }
}
