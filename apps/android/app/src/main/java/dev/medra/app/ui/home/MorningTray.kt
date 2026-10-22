package dev.medra.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.MorningChange
import dev.medra.app.data.MorningState
import dev.medra.app.data.shiftTime
import dev.medra.app.ui.actions.MedraSwitch
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.toneColor
import kotlinx.coroutines.launch

/** How far one press of the time's arrows moves the morning summary. */
const val MORNING_STEP_MINUTES = 15

/** The time of day in a moment the server sends ("2026-10-23T07:00+02:00"), or null. */
fun clockOf(moment: String?): String? = moment?.takeIf { it.length >= 16 }?.substring(11, 16)

/**
 * The morning summary's choices, as a tray in place: whether it comes every morning, its time in steps of
 * [MORNING_STEP_MINUTES], and whether it also arrives as a notification. Each change shows what the server read back; one
 * that did not reach it says so and changes nothing. [withSwitch] leaves out the on/off row where a switch is already shown.
 */
@Composable
fun MorningTray(state: MorningState, onChange: suspend (MorningChange) -> Boolean, modifier: Modifier = Modifier, withSwitch: Boolean = true, onRefresh: (() -> Unit)? = null) {
  val colors = MaterialTheme.colorScheme
  val scope = rememberCoroutineScope()
  var failed by remember { mutableStateOf(false) }
  fun change(c: MorningChange) { scope.launch { failed = !onChange(c) } }
  Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.surfaceContainer).padding(horizontal = 14.dp, vertical = 8.dp).testTag("morning-tray"),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    if (withSwitch) {
      Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.morning_every_day), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        MedraSwitch(state.on, { change(MorningChange(on = it)) }, Modifier.testTag("morning-on"), label = stringResource(R.string.morning_every_day))
      }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(R.string.morning_time), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
      StepIcon("chevron-left", stringResource(R.string.morning_earlier)) { change(MorningChange(at = shiftTime(state.at, -MORNING_STEP_MINUTES))) }
      Text(state.at, Modifier.widthIn(min = 56.dp).testTag("morning-at"), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
      StepIcon("chevron-right", stringResource(R.string.morning_later)) { change(MorningChange(at = shiftTime(state.at, MORNING_STEP_MINUTES))) }
    }
    if (state.on && state.moved) clockOf(state.next)?.let { Meta(stringResource(R.string.morning_moved, it)) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(R.string.morning_notify), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
      MedraSwitch(state.notify, { change(MorningChange(notify = it)) }, Modifier.testTag("morning-notify"), label = stringResource(R.string.morning_notify))
    }
    onRefresh?.let { refresh ->
      Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), onClick = refresh), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.day_card_refresh), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        lucide("refresh-cw")?.let { Icon(it, null, Modifier.padding(end = 11.dp).size(18.dp), tint = colors.onSurfaceVariant) }
      }
    }
    if (failed) Meta(stringResource(R.string.morning_unreachable), color = toneColor(Tone.Danger))
  }
}

@Composable
private fun StepIcon(name: String, label: String, onClick: () -> Unit) {
  Box(Modifier.size(40.dp).semantics { contentDescription = label }.pressTone(CircleShape, onClick = onClick), contentAlignment = Alignment.Center) {
    lucide(name)?.let { Icon(it, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}
