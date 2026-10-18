package dev.medra.app.ui.home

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
 * The card the assistant prepared for the day, under the greeting. It takes no room until there is something to show:
 * a quiet status line while the first card of the day is asked for (no grey shapes), the card coming into focus when it
 * arrives, and nothing at all when the backend has none or cannot be reached.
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
) {
  if (state.phase == DayCardPhase.Hidden) return
  val motion = LocalMotion.current
  // The room the card takes changes smoothly when it arrives, so what is below it does not jump.
  Column(modifier.fillMaxWidth().then(if (motion.reduced) Modifier else Modifier.animateContentSize()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    when {
      state.phase == DayCardPhase.Loading -> StatusText(stringResource(R.string.day_card_loading), working = true, delayMillis = settings.statusDelayMillis)
      state.screen?.piece != null -> {
        val piece = state.screen.piece!!
        // A new card of the same day plays its entrance again; one that was already there does not.
        key(state.card?.createdAt) {
          val animate = remember { state.fresh }
          val stagger = remember { Stagger(motion.staggerMillis) }
          LaunchedEffect(Unit) { onArrived() }
          Box(Modifier.heightIn(max = settings.maxHeightDp.dp).verticalScroll(rememberScrollState())) {
            ProvideLive(state.screen.live) { ProvideSay(onSay) { ProvideTap(onPress) { ScreenIn(piece, animate, stagger) } } }
          }
        }
        if (settings.showActions) DayCardActions(state, onRefresh, onAsk)
      }
    }
  }
}

/** One quiet line under the card: what is going on at the left, and two small icons at the right. */
@Composable
private fun DayCardActions(state: DayCardState, onRefresh: () -> Unit, onAsk: () -> Unit) {
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.weight(1f)) {
      when {
        state.refreshing -> StatusText(stringResource(R.string.day_card_refreshing), working = true)
        state.refreshFailed -> StatusText(stringResource(R.string.day_card_refresh_failed))
      }
    }
    ActionIcon("message-circle", stringResource(R.string.day_card_ask), onAsk)
    ActionIcon("refresh-cw", stringResource(R.string.day_card_refresh), onRefresh)
  }
}

@Composable
private fun ActionIcon(name: String, label: String, onClick: () -> Unit) {
  Box(Modifier.size(40.dp).semantics { contentDescription = label }.pressTone(CircleShape, onClick = onClick), contentAlignment = Alignment.Center) {
    lucide(name)?.let { Icon(it, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}
