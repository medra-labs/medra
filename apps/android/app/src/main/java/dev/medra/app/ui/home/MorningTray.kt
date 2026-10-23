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
 * The morning summary's choices, as a tray (in a sheet over the home, and in place in Notificaciones): whether it comes every morning, its time in steps of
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
      // The whole row is the switch, with its name said once (the switch's own label would print it a second time).
      Box(Modifier.testTag("morning-on")) { ToggleRow(stringResource(R.string.morning_every_day), state.on) { change(MorningChange(on = it)) } }
    }
    TimeStepper(stringResource(R.string.morning_time), state.at, "morning-at") { change(MorningChange(at = it)) }
    if (state.on && state.moved) clockOf(state.next)?.let { Meta(stringResource(R.string.morning_moved, it)) }
    Box(Modifier.testTag("morning-notify")) { ToggleRow(stringResource(R.string.morning_notify), state.notify) { change(MorningChange(notify = it)) } }
    onRefresh?.let { refresh ->
      Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), onClick = refresh), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.day_card_refresh), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        lucide("refresh-cw")?.let { Icon(it, null, Modifier.padding(end = 11.dp).size(18.dp), tint = colors.onSurfaceVariant) }
      }
    }
    if (failed) Meta(stringResource(R.string.morning_unreachable), color = toneColor(Tone.Danger))
  }
}

/**
 * A time of day chosen with two arrows, [MORNING_STEP_MINUTES] at a time: the one way Medra asks for a time (the morning
 * summary, a routine's hour, the hours a routine runs between), so a time is never typed by hand as HH:MM.
 */
@Composable
fun TimeStepper(label: String, at: String, tag: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
  Row(modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    StepIcon("chevron-left", stringResource(R.string.morning_earlier)) { onChange(shiftTime(at, -MORNING_STEP_MINUTES)) }
    Text(at, Modifier.widthIn(min = 56.dp).testTag(tag), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    StepIcon("chevron-right", stringResource(R.string.morning_later)) { onChange(shiftTime(at, MORNING_STEP_MINUTES)) }
  }
}

@Composable
private fun StepIcon(name: String, label: String, onClick: () -> Unit) {
  Box(Modifier.size(40.dp).semantics { contentDescription = label }.pressTone(CircleShape, onClick = onClick), contentAlignment = Alignment.Center) {
    lucide(name)?.let { Icon(it, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}
