package dev.medra.app.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.contract.Layout
import dev.medra.app.contract.Piece
import dev.medra.app.data.MorningChange
import dev.medra.app.data.MorningState
import dev.medra.app.settings.DayCardSettings
import dev.medra.app.ui.chat.ScreenIn
import dev.medra.app.ui.components.FadingLines
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.StatusText
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.Stagger
import dev.medra.app.ui.motion.WipeIn
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.ChoiceGroup
import dev.medra.app.ui.render.PieceView
import dev.medra.app.ui.render.ProvideLive
import dev.medra.app.ui.render.ProvideSay
import dev.medra.app.ui.render.ProvideTap
import dev.medra.app.ui.render.lucide
import dev.medra.app.widgets.DayFace
import dev.medra.app.widgets.dayFace

/**
 * The card the assistant prepared for the day, as a block of the home. It takes no room until there is something to show:
 * a quiet status line while the first card of the day is asked for (no grey shapes), the card coming into focus when it
 * arrives, and nothing at all when the backend has none or cannot be reached. Given a size (its block), the card's pieces
 * fit it whole, never cut ([FitColumn]): all of them when they fit; otherwise as many as fit and "Show N more", which opens
 * the whole card in a sheet; and when not even the first fits, the card's face (its icon, title and first sentence), which
 * opens it. Its two actions stand beside it, so the card and its actions take the block's height together. The morning
 * summary's settings open in a sheet too: a block keeps its size, so nothing that opens from it can be hidden inside it.
 * Over a photo the actions sit on [glass].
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
  var whole by rememberSaveable { mutableStateOf(false) }
  val morningHere = morning?.takeIf { it.enabled }
  if (morningHere != null) {
    HomeSheet(tray, stringResource(R.string.morning_name), onDismiss = { tray = false }) {
      MorningTray(morningHere, onMorning, Modifier.padding(horizontal = 12.dp), onRefresh = if (state.phase == DayCardPhase.Hidden) null else ({ tray = false; onRefresh() }))
    }
  }
  if (state.phase == DayCardPhase.Hidden) {
    // Before its time there is no card for today: one quiet line says when it comes, and its settings open from it.
    val pending = morningHere?.takeIf { it.on && !it.madeToday }?.let { clockOf(it.next) } ?: return
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      lucide("sunrise")?.let { Icon(it, null, Modifier.padding(start = 8.dp).size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
      Text(stringResource(R.string.morning_comes_at, pending), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      ActionIcon("settings-2", stringResource(R.string.morning_settings)) { tray = true }
    }
    return
  }
  val motion = LocalMotion.current
  val screen = state.screen
  val piece = screen?.piece
  Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    // The room the card takes changes smoothly when it arrives, so nothing jumps.
    Column(
      Modifier.weight(1f).heightIn(max = settings.maxHeightDp.dp).then(if (motion.reduced) Modifier else Modifier.animateContentSize()),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      when {
        state.phase == DayCardPhase.Loading -> StatusText(stringResource(R.string.day_card_loading), working = true, delayMillis = settings.statusDelayMillis)
        screen != null && piece != null -> {
          // A new card of the same day plays its entrance again; one that was already there does not.
          key(state.card?.createdAt) {
            val animate = remember { state.fresh }
            val stagger = remember { Stagger(motion.staggerMillis) }
            LaunchedEffect(Unit) { onArrived() }
            val pieces = if (piece is Piece.Group && piece.layout != Layout.Row) piece.children else listOf(piece)
            val face = remember(piece) { dayFace(state.card?.date.orEmpty(), piece) }
            ProvideLive(screen.live) {
              ProvideSay(onSay) {
                ProvideTap(onPress) {
                  ChoiceGroup(piece.id, pieces) {
                    FitColumn(
                      pieces.size,
                      Modifier.fillMaxWidth(),
                      gap = 8.dp,
                      // What is going on with the card is said above it.
                      head = if (state.refreshing || state.refreshFailed) ({ _ -> DayCardStatus(state) }) else null,
                      tail = { left -> MoreLine(left) { whole = true } },
                    ) { i, compact ->
                      if (compact) DayFaceRow(face) { whole = true }
                      else WipeIn(animate, stagger) { PieceView(pieces[i]) }
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
    if (piece != null && settings.showActions) DayCardActions(onRefresh, onAsk, glass, if (morningHere != null) ({ tray = true }) else null)
  }
  if (screen != null && piece != null) {
    HomeSheet(whole, stringResource(R.string.block_day_card), onDismiss = { whole = false }) {
      Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        DayCardStatus(state)
        ProvideLive(screen.live) { ProvideSay(onSay) { ProvideTap(onPress) { ScreenIn(piece, animate = false, stagger = remember { Stagger(0) }) } } }
      }
    }
  }
}

@Composable
private fun DayCardStatus(state: DayCardState) {
  when {
    state.refreshing -> StatusText(stringResource(R.string.day_card_refreshing), working = true)
    state.refreshFailed -> StatusText(stringResource(R.string.day_card_refresh_failed))
  }
}

/**
 * The card in one glance, for a block too short for its first piece: its icon, its title and its first sentence, the same
 * face the day widget shows. A tap opens the whole card.
 */
@Composable
private fun DayFaceRow(face: DayFace?, onOpen: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val title = face?.title ?: stringResource(R.string.block_day_card)
  Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.surfaceVariant)
      .pressTone(RoundedCornerShape(20.dp), role = Role.Button, onClick = onOpen)
      .semantics(mergeDescendants = true) {}.padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(Modifier.size(40.dp).background(colors.surfaceContainer, CircleShape), contentAlignment = Alignment.Center) {
      lucide(face?.icon ?: "calendar")?.let { Icon(it, null, Modifier.size(20.dp)) }
    }
    Column(Modifier.weight(1f)) {
      // The chevron says the face opens: the rest of the card is a tap away.
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        FadingText(title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
        lucide("chevron-right")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant) }
      }
      face?.text?.let { FadingLines(it, maxLines = 2, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
    }
  }
}

/** "Show N more" under the pieces that fit: it opens the whole card. */
@Composable
private fun MoreLine(left: Int, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onClick).padding(horizontal = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(stringResource(R.string.rows_more, left), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
    lucide("chevron-right")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant) }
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
