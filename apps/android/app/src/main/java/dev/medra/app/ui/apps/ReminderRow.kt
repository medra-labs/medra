package dev.medra.app.ui.apps

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.Reminder
import dev.medra.app.reminders.Reminders
import dev.medra.app.ui.actions.MedraSwitch
import dev.medra.app.ui.actions.disclosureIn
import dev.medra.app.ui.actions.disclosureOut
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide

/** How much one tap moves a reminder: half an hour for a time, half an hour for how often. Settings with defaults. */
data class ReminderSteps(val minutes: Int = 30, val everyHours: Double = 0.5, val minEveryHours: Double = 0.5, val maxEveryHours: Double = 12.0)

/** A time HH:MM moved by [minutes], kept within the day. */
fun shifted(time: String, minutes: Int): String {
  val (h, m) = time.split(":").map { it.toIntOrNull() ?: 0 }
  val total = ((h * 60 + m + minutes) % 1440 + 1440) % 1440
  return "%02d:%02d".format(total / 60, total % 60)
}

/**
 * The app's reminder under its screen: one switch turns it on or off, and its line says when. Tapping the line opens
 * two buttons that move it (earlier or later, or more or less often), in place. The first time it is on, Android asks
 * for notifications with its own dialog; without them the line says the reminder cannot show.
 */
@Composable
fun ReminderRow(reminder: Reminder, set: (Map<String, Any>) -> Unit, steps: ReminderSteps = ReminderSteps()) {
  val context = LocalContext.current
  val colors = MaterialTheme.colorScheme
  var open by rememberSaveable { mutableStateOf(false) }
  var allowed by remember { mutableStateOf(Reminders.canNotify(context)) }
  val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
  LaunchedEffect(reminder.on) {
    if (reminder.on && !allowed && Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
  }
  val line = when {
    !reminder.on -> stringResource(R.string.reminder_off)
    reminder.at != null -> stringResource(R.string.reminder_at, reminder.at)
    else -> stringResource(R.string.reminder_every, (reminder.every ?: 0.0).let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }, reminder.start.orEmpty(), reminder.end.orEmpty())
  }
  Column(Modifier.fillMaxWidth().background(colors.surfaceVariant, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      lucide(if (reminder.on) "bell-ring" else "bell-off")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
      Column(Modifier.weight(1f).pressTone(RoundedCornerShape(12.dp), enabled = reminder.on) { open = !open }) {
        Text(stringResource(R.string.reminder_label), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Meta(line)
      }
      val name = stringResource(R.string.reminder_label)
      MedraSwitch(reminder.on, { on -> set(mapOf("on" to on)); if (!on) open = false }, Modifier.semantics { contentDescription = name })
    }
    if (reminder.on && !allowed) Meta(stringResource(R.string.reminder_no_permission), color = colors.error)
    AnimatedVisibility(open && reminder.on, enter = disclosureIn(), exit = disclosureOut()) {
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (reminder.at != null) {
          Chip(stringResource(R.string.reminder_earlier)) { set(mapOf("at" to shifted(reminder.at, -steps.minutes))) }
          Chip(stringResource(R.string.reminder_later)) { set(mapOf("at" to shifted(reminder.at, steps.minutes))) }
        } else {
          val every = reminder.every ?: 2.0
          Chip(stringResource(R.string.reminder_more_often)) { set(mapOf("every" to (every - steps.everyHours).coerceAtLeast(steps.minEveryHours))) }
          Chip(stringResource(R.string.reminder_less_often)) { set(mapOf("every" to (every + steps.everyHours).coerceAtMost(steps.maxEveryHours))) }
        }
      }
    }
  }
}

@Composable
private fun Chip(label: String, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Text(label, style = MaterialTheme.typography.labelLarge, color = colors.onSurface, modifier = Modifier.background(colors.surfaceContainer, CircleShape).pressTone(CircleShape, onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp))
}
