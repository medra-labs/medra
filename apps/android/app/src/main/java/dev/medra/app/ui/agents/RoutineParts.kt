package dev.medra.app.ui.agents

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.CardNeed
import dev.medra.app.data.Routine
import dev.medra.app.ui.actions.ActionButton
import dev.medra.app.ui.actions.ActionVariant
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.toneColor

/** The width of a part's name on the left, the same for "Cuándo", "Solo si", "Pasos" and "Al terminar". */
internal val PART_LABEL = 88.dp

/** One part of a routine's card: its name on the left in grey, what it says on the right. Every part goes through here. */
@Composable
internal fun PartRow(label: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
  Row(modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(label, Modifier.width(PART_LABEL).padding(top = 2.dp).semantics { heading() }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
  }
}

/**
 * One thing the card says of a routine, a problem or a warning, in one component: its words, its fix line and, where one
 * applies, the button to the setting. A problem blocks Activar and takes the warning tone; a warning is said in grey.
 */
@Composable
internal fun NeedLine(need: CardNeed, blocking: Boolean, onFix: (FixPlace) -> Unit) {
  val place = fixPlaceOf(need.where)
  Column(Modifier.fillMaxWidth().testTag(if (blocking) "card-problem" else "card-warning"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(need.text, style = MaterialTheme.typography.bodyMedium, color = if (blocking) toneColor(Tone.Warn) else MaterialTheme.colorScheme.onSurfaceVariant)
    need.fix?.let { Meta(it) }
    if (place != null) MedraButton(onClick = { onFix(place) }, label = stringResource(R.string.card_fix_open), icon = "settings", variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
  }
}

/** What the card says before its buttons: why Medra proposed it, its status lines, its problems and its warnings. */
@Composable
internal fun RoutineNotices(routine: Routine, view: CardView, onFix: (FixPlace) -> Unit) {
  originLine(routine)?.let { o ->
    Meta(
      when (o.period) {
        "nights" -> pluralStringResource(R.plurals.card_origin_nights, o.of, o.seen, o.of)
        "visits" -> pluralStringResource(R.plurals.card_origin_visits, o.of, o.seen, o.of, o.place.orEmpty())
        else -> pluralStringResource(R.plurals.card_origin_days, o.of, o.seen, o.of)
      },
    )
  }
  view.fill?.let { FillLines(routine, it) }
  view.status.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("card-status")) }
  view.blockers.forEach { NeedLine(it, blocking = true, onFix = onFix) }
  view.warnings.forEach { NeedLine(it, blocking = false, onFix = onFix) }
}

/** The names of the person's apps by id, for "Escribe en" on a routine that fills one; empty until read. */
val LocalAppNames = androidx.compose.runtime.compositionLocalOf<Map<String, String>> { emptyMap() }

/** Where a change to how a routine fills its app goes (its notification), by the routine's id; null shows it read-only. */
val LocalFillChange = androidx.compose.runtime.compositionLocalOf<((String, dev.medra.app.data.RoutineFill) -> Unit)?> { null }

/** What each source a routine reads is called (services wake/reads.py, `READS`); one the phone does not know shows its key. */
@androidx.annotation.StringRes
fun readWords(key: String): Int? = when (key) {
  "weather_here" -> R.string.read_weather_here
  "apps_today" -> R.string.read_apps_today
  "away_block" -> R.string.read_away_block
  "calendar_today" -> R.string.read_calendar_today
  "sleep_last_night" -> R.string.read_sleep_last_night
  else -> null
}

@androidx.annotation.StringRes
fun notifyWords(mode: FillNotify): Int = when (mode) {
  FillNotify.Always -> R.string.fill_notify_always
  FillNotify.Changed -> R.string.fill_notify_changed
  FillNotify.Never -> R.string.fill_notify_never
}

/**
 * A routine that fills an app: the app it writes in, what it reads first, and when it notifies, which the person changes
 * here in one tap (the rest of how it fills is changed by talking, or in the server's config).
 */
@Composable
private fun FillLines(routine: Routine, fill: FillView) {
  val names = LocalAppNames.current
  val change = LocalFillChange.current
  PartRow(stringResource(R.string.card_fills), Modifier.testTag("card-fills")) { Text(names[fill.app] ?: fill.app, style = MaterialTheme.typography.bodyMedium) }
  if (fill.reads.isNotEmpty()) {
    val words = fill.reads.map { key -> readWords(key)?.let { stringResource(it) } ?: key }
    PartRow(stringResource(R.string.card_reads)) { Text(words.joinToString(", "), style = MaterialTheme.typography.bodyMedium) }
  }
  PartRow(stringResource(R.string.card_fill_notify)) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      FillNotify.entries.forEach { mode ->
        val chosen = mode == fill.notify
        MedraButton(
          onClick = { if (!chosen) change?.invoke(routine.id, (routine.fill ?: dev.medra.app.data.RoutineFill()).copy(notify = mode.key)) },
          label = stringResource(notifyWords(mode)),
          variant = if (chosen) ButtonVariant.Tonal else ButtonVariant.Ghost,
          size = ButtonSize.Sm,
          enabled = change != null || chosen,
          modifier = Modifier.testTag("fill-notify-${mode.key}"),
        )
      }
    }
  }
}

/**
 * The notes a thinking agent's routine keeps between runs, for the person to read, change or clear. The check saves only
 * when something changed; Borrar empties them. Both read the notes back before they say done.
 */
@Composable
internal fun NotesEditor(notes: String, onSave: suspend (String) -> Boolean) {
  var draft by remember(notes) { mutableStateOf(notes) }
  val colors = MaterialTheme.colorScheme
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val tray by animateColorAsState(if (focused) colors.surfaceContainerHigh else colors.surfaceContainer, LocalMotion.current.press(), label = "notes")
  val label = stringResource(R.string.card_notes)
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Meta(label)
    BasicTextField(
      draft,
      { draft = it },
      Modifier.fillMaxWidth().heightIn(min = 44.dp).background(tray, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp).testTag("card-notes").semantics { contentDescription = label },
      textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.secondary),
      cursorBrush = SolidColor(colors.onSurface),
      minLines = 2,
      interactionSource = source,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      ActionButton(
        label = stringResource(R.string.plan_save),
        workingLabel = stringResource(R.string.plan_saving),
        doneLabel = stringResource(R.string.plan_saved),
        errorLabel = stringResource(R.string.plan_save_failed),
        icon = "check",
        variant = ActionVariant.Ghost,
        enabled = draft.trim() != notes.trim(),
        action = { onSave(draft.trim()) },
      )
      ActionButton(
        label = stringResource(R.string.card_notes_clear),
        workingLabel = stringResource(R.string.card_notes_clearing),
        doneLabel = stringResource(R.string.card_notes_cleared),
        errorLabel = stringResource(R.string.card_notes_failed),
        icon = "eraser",
        variant = ActionVariant.Ghost,
        action = { onSave("") },
      )
    }
  }
}

/** The words for what a step would have done with the last real start. */
@Composable
internal fun wouldWord(would: String): String =
  stringResource(
    when (would) {
      "run" -> R.string.card_would_run
      "skip" -> R.string.card_would_skip
      else -> R.string.card_would_unknown
    },
  )

/** Opens the page of Android's settings where a fix is made; a page the phone does not have falls back to Medra's own. */
fun openFix(context: Context, place: FixPlace) {
  val app = Uri.parse("package:${context.packageName}")
  val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
  val intent = when (place) {
    FixPlace.AppDetails -> details
    FixPlace.NotificationAccess -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    FixPlace.DndAccess -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
    FixPlace.ExactAlarms -> if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app) else details
    FixPlace.FullScreen -> if (Build.VERSION.SDK_INT >= 34) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, app) else details
    FixPlace.AppNotifications -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    FixPlace.Battery -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    else -> return
  }
  runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { runCatching { context.startActivity(details.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}

/** The fix button's target: Android's settings directly, Medra's own screens through [inApp]. */
@Composable
internal fun rememberFix(inApp: (FixPlace) -> Unit): (FixPlace) -> Unit {
  val context = LocalContext.current
  return remember(context, inApp) { { place: FixPlace -> if (place.android) openFix(context, place) else inApp(place) } }
}
