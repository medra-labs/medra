package dev.medra.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import android.text.format.DateFormat
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.medra.app.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.medra.app.settings.ControlSettings
import dev.medra.app.settings.LocalControlSettings
import dev.medra.app.ui.actions.MedraSwitch
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.components.PickerItem
import dev.medra.app.ui.components.PickerSearch
import dev.medra.app.ui.components.SearchPicker
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.LocalOpenMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.close
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.timeline
import dev.medra.app.ui.render.lucide

/*
 * The standard controls of settings and editors (docs/DESIGN.md, "Settings and standard controls"). A row is an icon where
 * it helps, a short name and the current value as one grey line under it, never a paragraph. Yes or no is a switch at the
 * end of the row; a choice is a segmented button, a list that opens in its own row with a check on the chosen one, or a
 * picker with search, as [choiceKindOf] says. Every screen goes through these.
 */

/** One option of a choice: the value it keeps (null for "none"), its words and, rarely, a line that says what it does. */
data class SettingOption(val key: String?, val label: String, val hint: String? = null)

/** How a choice is shown. */
enum class ChoiceKind { Segmented, List, Search }

/**
 * The one rule for every choice: up to [ControlSettings.segmentedMax] short options with no line under them are a
 * segmented button; up to [ControlSettings.listMax], or any with longer words or a line under them, a list that opens in
 * the row; more than that, a picker with search.
 */
fun choiceKindOf(options: List<SettingOption>, look: ControlSettings = ControlSettings()): ChoiceKind =
  when {
    options.size > look.listMax -> ChoiceKind.Search
    options.size in 2..look.segmentedMax && options.all { it.hint == null && it.label.length <= look.segmentedLabelChars } -> ChoiceKind.Segmented
    else -> ChoiceKind.List
  }

/** A group of rows in one tone block, under its short heading. */
@Composable
fun SettingsGroup(heading: String?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  Column(modifier.fillMaxWidth()) {
    if (heading != null) {
      Text(heading, Modifier.padding(start = 8.dp, top = 16.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(6.dp)) { content() }
  }
}

/**
 * A row: [icon], [title] and the current [value] in one line under it. With [onClick] it is a button and ends in a chevron,
 * unless [trailing] says what ends it (a switch, a lock, a chevron that turns).
 */
@Composable
fun SettingRow(
  title: String,
  modifier: Modifier = Modifier,
  icon: String? = null,
  value: String? = null,
  valueTag: String? = null,
  onClick: (() -> Unit)? = null,
  role: Role = Role.Button,
  trailing: (@Composable () -> Unit)? = null,
) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(16.dp)
  Row(
    modifier.fillMaxWidth().heightIn(min = 56.dp).clip(shape)
      .then(if (onClick != null) Modifier.pressTone(shape, role = role, onClick = onClick) else Modifier)
      .padding(horizontal = 14.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    if (icon != null) lucide(icon)?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      FadingText(title, style = MaterialTheme.typography.bodyLarge)
      if (value != null) FadingText(value, if (valueTag != null) Modifier.testTag(valueTag) else Modifier, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
    when {
      trailing != null -> trailing()
      onClick != null -> lucide("chevron-right")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
    }
  }
}

/** Yes or no, applied at once: the switch at the end of its row, and the whole row turns it. */
@Composable
fun SwitchSetting(title: String, checked: Boolean, onChecked: (Boolean) -> Unit, modifier: Modifier = Modifier, icon: String? = null, value: String? = null, enabled: Boolean = true, switchTag: String? = null) {
  SettingRow(title, modifier, icon = icon, value = value, onClick = if (enabled) ({ onChecked(!checked) }) else null, role = Role.Switch) {
    MedraSwitch(checked, onChecked, (if (switchTag != null) Modifier.testTag(switchTag) else Modifier).semantics { contentDescription = title }, enabled = enabled)
  }
}

/**
 * A choice among [options], shown the way [choiceKindOf] says. A segmented button sits under its title. Otherwise the row
 * shows the chosen option as its value and opens in place into the options, the chosen one in the fill tone with a check;
 * a pick is kept at once and the list stays open, so the check is seen to move, until the row is tapped again. [open] and
 * [onToggle] hold it open from outside (a view model that opens one row at a time); without them the row holds itself.
 * [optionTag] names each option for tests, whichever way it is drawn. [below] goes under the options while open (an error,
 * a way back to the server's value).
 */
@Composable
fun ChoiceSetting(
  title: String,
  options: List<SettingOption>,
  selected: String?,
  onChoose: (String?) -> Unit,
  modifier: Modifier = Modifier,
  icon: String? = null,
  /** What the row says when nothing chosen is among the options. */
  unset: String? = null,
  valueTag: String? = null,
  /** The row's value when it should say more than the chosen option's words (a value Medra learned). */
  valueText: String? = null,
  optionTag: (String?) -> String = { "choice:${it ?: "none"}" },
  open: Boolean? = null,
  onToggle: (() -> Unit)? = null,
  below: (@Composable () -> Unit)? = null,
) {
  val colors = MaterialTheme.colorScheme
  val kind = choiceKindOf(options, LocalControlSettings.current)
  val chosen = options.firstOrNull { it.key == selected }
  if (kind == ChoiceKind.Segmented) {
    Column(modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (icon != null) lucide(icon)?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
        FadingText(title, style = MaterialTheme.typography.bodyLarge)
      }
      Segmented(options, selected, onChoose, optionTag)
      below?.invoke()
    }
    return
  }
  var own by rememberSaveable { mutableStateOf(false) }
  val isOpen = open ?: own
  val toggle = onToggle ?: { own = !own }
  val motion = LocalMotion.current
  val t = LocalOpenMotion.current.timeline(motion)
  Column(modifier.fillMaxWidth().animateContentSize(if (isOpen) motion.open() else motion.close())) {
    SettingRow(title, icon = icon, value = valueText ?: chosen?.label ?: unset, valueTag = valueTag, onClick = toggle) {
      lucide(if (isOpen) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
    }
    AnimatedVisibility(isOpen, enter = fadeIn(tween(t.contentOpen, t.contentDelay, MedraEase)), exit = fadeOut(tween(t.contentLeave, easing = MedraEase))) {
      Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (kind == ChoiceKind.Search) {
          var query by rememberSaveable { mutableStateOf("") }
          var picking by rememberSaveable { mutableStateOf(true) }
          val items = options.map { PickerItem(it.key ?: NONE, it.label, it.hint) }
          SearchPicker(
            label = title,
            items = PickerSearch.filter(query, items),
            chosen = selected ?: NONE,
            chosenTitle = chosen?.label,
            query = query,
            onQuery = { query = it },
            open = picking,
            onOpen = { picking = it },
            onPick = { key -> onChoose(key.takeUnless { it == NONE }); query = "" },
            tag = optionTag(null).substringBeforeLast(':'),
          )
        } else {
          for (option in options) CheckOption(option.label, option.key == selected, optionTag(option.key), option.hint) { onChoose(option.key) }
        }
        below?.invoke()
      }
    }
  }
}

private const val NONE = "\u0000none"

/** A segmented button: equal widths on one row, the chosen segment in the fill tone, the rest on a surface tone. */
@Composable
fun Segmented(options: List<SettingOption>, selected: String?, onChoose: (String?) -> Unit, optionTag: (String?) -> String, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
    options.forEachIndexed { i, option ->
      SegmentedButton(
        selected = option.key == selected,
        onClick = { onChoose(option.key) },
        shape = SegmentedButtonDefaults.itemShape(i, options.size),
        modifier = Modifier.testTag(optionTag(option.key)),
        colors = SegmentedButtonDefaults.colors(
          activeContainerColor = colors.primary,
          activeContentColor = colors.onPrimary,
          activeBorderColor = Color.Transparent,
          inactiveContainerColor = colors.surfaceContainer,
          inactiveContentColor = colors.onSurface,
          inactiveBorderColor = Color.Transparent,
        ),
        label = { FadingText(option.label, style = MaterialTheme.typography.labelLarge) },
      )
    }
  }
}

/**
 * One option of a list that opens in its row: its words and, rarely, a line under them. Chosen is the fill tone and a check
 * at its end, so it does not rest on the tone alone.
 */
@Composable
fun CheckOption(title: String, chosen: Boolean, tag: String, hint: String? = null, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val ground by animateColorAsState(if (chosen) colors.primary else colors.surfaceContainer, motion.press(), label = "choice tone")
  val ink by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurface, motion.press(), label = "choice ink")
  Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).background(ground).semantics { selected = chosen }
      .pressTone(RoundedCornerShape(16.dp), role = Role.RadioButton, onClick = onClick).padding(horizontal = 14.dp, vertical = if (hint != null) 10.dp else 12.dp).testTag(tag),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(title, style = MaterialTheme.typography.bodyLarge, color = ink)
      if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = 0.75f))
    }
    if (chosen) lucide("check")?.let { Icon(it, null, Modifier.size(18.dp), tint = ink) }
  }
}

/** "HH:MM" as hour and minute, or 08:00 when it is not a time. */
fun timeParts(at: String): Pair<Int, Int> {
  val parts = at.trim().split(':')
  val h = parts.getOrNull(0)?.toIntOrNull()?.takeIf { it in 0..23 }
  val m = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0..59 }
  return if (h == null || m == null) 8 to 0 else h to m
}

/** An hour and a minute as "HH:MM". */
fun timeText(hour: Int, minute: Int): String = "%02d:%02d".format(hour.coerceIn(0, 23), minute.coerceIn(0, 59))

/**
 * A time of day (docs/DESIGN.md, "Settings and standard controls"): the row shows it, and a tap opens Material's time
 * picker, with its toggle to type it. Done keeps it, Cancel leaves it. [tag] is on the time the row shows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeSetting(label: String, at: String, tag: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
  var open by rememberSaveable(tag) { mutableStateOf(false) }
  SettingRow(label, modifier.testTag("$tag-row"), value = at, valueTag = tag, onClick = { open = true }) {
    lucide("clock")?.let { Icon(it, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
  if (open) {
    val (hour, minute) = timeParts(at)
    val state = rememberTimePickerState(hour, minute, is24Hour = DateFormat.is24HourFormat(LocalContext.current))
    var mode by remember { mutableStateOf(TimePickerDisplayMode.Picker) }
    TimePickerDialog(
      onDismissRequest = { open = false },
      confirmButton = { TextButton({ open = false; onChange(timeText(state.hour, state.minute)) }, Modifier.testTag("$tag-done")) { Text(stringResource(R.string.done)) } },
      title = { TimePickerDialogDefaults.Title(displayMode = mode) },
      modeToggleButton = {
        TimePickerDialogDefaults.DisplayModeToggle(
          onDisplayModeChange = { mode = if (mode == TimePickerDisplayMode.Picker) TimePickerDisplayMode.Input else TimePickerDisplayMode.Picker },
          displayMode = mode,
        )
      },
      dismissButton = { TextButton({ open = false }, Modifier.testTag("$tag-cancel")) { Text(stringResource(R.string.cancel)) } },
    ) {
      if (mode == TimePickerDisplayMode.Picker) TimePicker(state) else TimeInput(state)
    }
  }
}
