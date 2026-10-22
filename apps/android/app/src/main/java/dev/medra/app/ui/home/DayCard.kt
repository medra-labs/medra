package dev.medra.app.ui.home

import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import dev.medra.app.data.MorningChange
import dev.medra.app.data.MorningState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.settings.DayCardSettings
import dev.medra.app.ui.chat.ScreenIn
import dev.medra.app.ui.feedback.StatusText
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.Stagger
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.ProvideLive
import dev.medra.app.ui.render.ProvideSay
import dev.medra.app.ui.render.ProvideTap
import dev.medra.app.ui.render.lucide

/**
 * The card the assistant prepared for the day, as a block of the home. It takes no room until there is something to show:
 * a quiet status line while the first card of the day is asked for (no grey shapes), the card coming into focus when it
 * arrives, and nothing at all when the backend has none or cannot be reached. Given a size (its block), the card scrolls in
 * the room it has and its two actions stand beside it, so the card and its actions take the block's height together and a
 * short card leaves no empty strip under a separate row of actions. Over a photo the actions sit on [glass].
 */
@Composable
fun DayCardSection(
  state: DayCardState,
  settings: DayCardSettings,
  onRefresh: () -> Unit,
  onAsk: () -> Unit,
  onSay: (String) -> Unit,
  onPress: (String) -> Unit,
  onArrived: () -> Unit,
  modifier: Modifier = Modifier,
  glass: PhotoGlass = PhotoGlass(),
  /** The morning summary's choice: while it is on, today's card is the summary, and its settings open from here. */
  morning: MorningState? = null,
  onMorning: suspend (MorningChange) -> Boolean = { false },
) {
  var tray by rememberSaveable { mutableStateOf(false) }
  val morningHere = morning?.takeIf { it.enabled }
  if (state.phase == DayCardPhase.Hidden) {
    // Before its time there is no card for today: one quiet line says when it comes, and its settings open from it.
    val pending = morningHere?.takeIf { it.on && !it.madeToday }?.let { clockOf(it.next) } ?: return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        lucide("sunrise")?.let { Icon(it, null, Modifier.padding(start = 8.dp).size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text(stringResource(R.string.morning_comes_at, pending), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ActionIcon("settings-2", stringResource(R.string.morning_settings)) { tray = !tray }
      }
      if (tray) MorningTray(morningHere, onMorning)
    }
    return
  }
  val motion = LocalMotion.current
  val piece = state.screen?.piece
  Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    // The room the card takes changes smoothly when it arrives, so nothing jumps.
    Column(
      Modifier.weight(1f).heightIn(max = settings.maxHeightDp.dp).then(if (motion.reduced) Modifier else Modifier.animateContentSize()),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      when {
        state.phase == DayCardPhase.Loading -> StatusText(stringResource(R.string.day_card_loading), working = true, delayMillis = settings.statusDelayMillis)
        piece != null -> {
          // A new card of the same day plays its entrance again (and starts at its top); one that was already there does not.
          key(state.card?.createdAt) {
            val animate = remember { state.fresh }
            val stagger = remember { Stagger(motion.staggerMillis) }
            LaunchedEffect(Unit) { onArrived() }
            val scroll = rememberScrollState()
            // A card longer than its block fades out at the bottom, so it reads as more to scroll and not as cut off.
            val fade = settings.overflowFadeDp.dp
            Column(
              Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                drawContent()
                if (scroll.canScrollForward) {
                  val edge = fade.toPx().coerceAtMost(size.height / 2f)
                  drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - edge, endY = size.height), blendMode = BlendMode.DstIn)
                }
              }.verticalScroll(scroll),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              if (tray && morningHere != null) MorningTray(morningHere, onMorning, onRefresh = onRefresh)
              // What is going on with the card is said above it, where it shows however far the card was scrolled.
              when {
                state.refreshing -> StatusText(stringResource(R.string.day_card_refreshing), working = true)
                state.refreshFailed -> StatusText(stringResource(R.string.day_card_refresh_failed))
              }
              ProvideLive(state.screen.live) { ProvideSay(onSay) { ProvideTap(onPress) { ScreenIn(piece, animate, stagger) } } }
            }
          }
        }
      }
    }
    if (piece != null && settings.showActions) DayCardActions(onRefresh, onAsk, glass, if (morningHere != null) ({ tray = !tray }) else null)
  }
}

/** The card's small actions, one above the other at its side: ask about it, prepare a new one, and the morning summary's settings. */
@Composable
private fun DayCardActions(onRefresh: () -> Unit, onAsk: () -> Unit, glass: PhotoGlass, onMorning: (() -> Unit)?) {
  Column(Modifier.photoGlass(glass, corner = 20.dp)) {
    ActionIcon("message-circle", stringResource(R.string.day_card_ask), onAsk)
    // Two fit a one-row block: with the morning summary, its settings take the second place and the refresh moves into them.
    if (onMorning != null) ActionIcon("sunrise", stringResource(R.string.morning_settings), onMorning)
    else ActionIcon("refresh-cw", stringResource(R.string.day_card_refresh), onRefresh)
  }
}

@Composable
private fun ActionIcon(name: String, label: String, onClick: () -> Unit) {
  Box(Modifier.size(40.dp).semantics { contentDescription = label }.pressTone(CircleShape, onClick = onClick), contentAlignment = Alignment.Center) {
    lucide(name)?.let { Icon(it, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}
