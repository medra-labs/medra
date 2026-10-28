package dev.medra.app.ui.agents

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.AppEntry
import dev.medra.app.data.DataField
import dev.medra.app.data.HomeEntity
import dev.medra.app.data.IdeaSlot
import dev.medra.app.data.PhoneChoices
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.components.PickerItem
import dev.medra.app.ui.components.PickerSearch
import dev.medra.app.ui.components.SearchPicker
import dev.medra.app.ui.motion.Disclosure
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.toneColor
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** What a slot's picker offers from the phone and the server, each null until it was read. */
data class SlotChoices(
  val devices: List<HomeEntity>? = null,
  val apps: List<AppEntry>? = null,
  val calendars: List<String>? = null,
  val bluetooth: List<String>? = null,
  val wifi: List<String>? = null,
  /** The person's filled apps, by id and name. */
  val filledApps: List<Pair<String, String>>? = null,
)

/**
 * One typed slot of a template, with the picker its type has (docs/PLATFORM.md, "Setting up without a terminal"): a device
 * by its name from Home Assistant, a place from "Lugares", an app from the phone's apps, a calendar, a Wi-Fi network or a
 * Bluetooth device by name, a contact from the system's picker, a time, minutes, or a text with "+ dato". Every slot goes
 * through here; nobody types an id or a brace.
 */
@Composable
internal fun SlotField(slot: IdeaSlot, value: JsonElement?, problem: SlotProblem?, choices: SlotChoices, places: List<String>, data: List<DataField>, onChange: (JsonElement?) -> Unit) {
  val text = (value as? JsonPrimitive)?.contentOrNull.orEmpty()
  val label = slot.label.ifBlank { slot.name }
  Column(Modifier.fillMaxWidth().testTag("slot-${slot.name}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    when (SlotKind.of(slot.type)) {
      SlotKind.Device -> {
        val devices = devicesFor(slot, choices.devices.orEmpty())
        if (choices.devices != null && devices.isEmpty()) Meta(stringResource(R.string.slot_no_devices))
        else NamePicker(label, devices.map { PickerItem(it.id, it.name) }, text, typed = false) { onChange(JsonPrimitive(it)) }
      }
      // Only a place the person already has can be chosen (the server checks it against "Lugares"), so with none there is
      // nothing to type: the line says where places come from.
      SlotKind.Place ->
        if (places.isEmpty()) { Meta(label); Meta(stringResource(R.string.slot_no_places)) }
        else NamePicker(label, places.map { PickerItem(it, it) }, text, typed = false) { onChange(JsonPrimitive(it)) }
      SlotKind.App -> NamePicker(label, choices.apps.orEmpty().filter { it.mini == null }.map { PickerItem(it.packageName, it.label) }, text, typed = false) { onChange(JsonPrimitive(it)) }
      SlotKind.Calendar -> NamePicker(label, choices.calendars.orEmpty().map { PickerItem(it, it) }, text, typed = true) { onChange(JsonPrimitive(it)) }
      SlotKind.Bluetooth -> NamePicker(label, choices.bluetooth.orEmpty().map { PickerItem(it, it) }, text, typed = true) { onChange(JsonPrimitive(it)) }
      SlotKind.Wifi -> NamePicker(label, choices.wifi.orEmpty().map { PickerItem(it, it) }, text, typed = true) { onChange(JsonPrimitive(it)) }
      SlotKind.Contact -> ContactPicker(label, text) { onChange(JsonPrimitive(it)) }
      SlotKind.Time -> dev.medra.app.ui.settings.TimeSetting(label, text.ifBlank { SLOT_TIME_START }, "slot-time-${slot.name}") { onChange(JsonPrimitive(it)) }
      SlotKind.Minutes -> MinutesPicker(label, slot, (value as? JsonPrimitive)?.intOrNull ?: slot.min ?: 0) { onChange(JsonPrimitive(it)) }
      SlotKind.Text -> DataTextField(label, text, data, "slot-text-${slot.name}") { onChange(JsonPrimitive(it)) }
      // Where the routine writes: Tu día, another of the person's filled apps, or a new one by the name typed.
      SlotKind.FilledApp -> {
        val homeDay = stringResource(R.string.slot_home_day)
        val newApp = stringResource(R.string.slot_new_filled)
        val items = filledAppItems(choices.filledApps.orEmpty(), text, homeDay) { newApp.format(it) }
        NamePicker(label, items, text, typed = true) { onChange(JsonPrimitive(filledAppValue(it, items))) }
      }
      null -> Meta(label)
    }
    // With no places there is nothing to choose: the line above says why, and "Elige uno" would only repeat it.
    problem?.takeUnless { SlotKind.of(slot.type) == SlotKind.Place && places.isEmpty() }?.let { SlotProblemLine(it, slot) }
  }
}

@Composable
private fun SlotProblemLine(problem: SlotProblem, slot: IdeaSlot) {
  val words = when (problem) {
    SlotProblem.Missing -> stringResource(R.string.slot_missing)
    SlotProblem.NotListed -> stringResource(R.string.slot_not_listed)
    SlotProblem.TooLong -> stringResource(R.string.slot_too_long)
    SlotProblem.OutOfRange -> stringResource(R.string.slot_out_of_range, slot.min ?: 0, slot.max ?: 1440)
    SlotProblem.Shape, SlotProblem.Unknown -> stringResource(R.string.slot_shape)
  }
  // Nothing chosen yet is not a mistake: it is said in grey. Anything else takes the warning tone.
  Meta(words, color = if (problem == SlotProblem.Missing) MaterialTheme.colorScheme.onSurfaceVariant else toneColor(Tone.Warn))
}

/**
 * Picking one thing by its name from a list (elastic-ui's Combobox, through [SearchPicker]). With [typed], a name not in
 * the list can be used as written ("Usar «Coche»"): a Wi-Fi or a Bluetooth device the phone cannot list is still a name.
 */
@Composable
private fun NamePicker(label: String, items: List<PickerItem>, chosen: String, typed: Boolean, onPick: (String) -> Unit) {
  var query by remember { mutableStateOf("") }
  var open by remember { mutableStateOf(false) }
  val shown = PickerSearch.filter(query, items)
  val asWritten = query.trim().takeIf { typed && it.isNotEmpty() && items.none { i -> i.title.equals(it, ignoreCase = true) } }
  SearchPicker(
    label = label,
    items = shown,
    chosen = chosen.ifBlank { null },
    chosenTitle = items.firstOrNull { it.key == chosen }?.title ?: chosen.ifBlank { null },
    query = query,
    onQuery = { query = it },
    open = open,
    onOpen = { open = it },
    onPick = { onPick(it); open = false; query = "" },
    footer = asWritten?.let { name -> { MedraButton(onClick = { onPick(name); open = false; query = "" }, label = stringResource(R.string.slot_use_name, name), icon = "plus", variant = ButtonVariant.Ghost) } },
  )
}

/** A contact from the system's own picker: Medra keeps only the name it answers with, and needs no access to the contacts. */
@Composable
private fun ContactPicker(label: String, chosen: String, onPick: (String) -> Unit) {
  val context = LocalContext.current
  val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri -> PhoneChoices.contactName(context, uri)?.let(onPick) }
  Meta(label)
  if (chosen.isNotBlank()) ValueChip(chosen, false) { launcher.launch(null) }
  else MedraButton(onClick = { launcher.launch(null) }, label = stringResource(R.string.slot_pick_contact), icon = "user", variant = ButtonVariant.Tonal)
}

/** Minutes with a stepper, kept inside the slot's range. */
@Composable
private fun MinutesPicker(label: String, slot: IdeaSlot, now: Int, onChange: (Int) -> Unit) {
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    StepButton("minus", stringResource(R.string.plan_less)) { onChange(minutesStepped(slot, now, -1)) }
    Text(stringResource(R.string.slot_minutes, now), Modifier.widthIn(min = 72.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    StepButton("plus", stringResource(R.string.plan_more)) { onChange(minutesStepped(slot, now, 1)) }
  }
}

/**
 * A text that may carry values of the run, by name: what the person reads is "Hasta las [hora de fin]", what is kept is the
 * value's token. The "+ dato" chip unfolds the values there are, and a tap puts one in at the cursor.
 */
@Composable
internal fun DataTextField(label: String, kept: String, fields: List<DataField>, tag: String, onChange: (String) -> Unit) {
  val colors = MaterialTheme.colorScheme
  // The cursor starts at the end, so a value added before the field was touched goes after the words already there.
  var field by remember(fields) { shownText(kept, fields).let { mutableStateOf(TextFieldValue(it, TextRange(it.length))) } }
  // The kept text changed from outside (the idea opened again): what is shown follows it.
  if (keptText(field.text, fields) != kept) field = TextFieldValue(shownText(kept, fields), TextRange(shownText(kept, fields).length))
  var picking by remember { mutableStateOf(false) }
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val tray by animateColorAsState(if (focused) colors.surfaceContainerHigh else colors.surfaceContainer, LocalMotion.current.press(), label = "slot text")
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Meta(label)
    BasicTextField(
      field,
      { field = it; onChange(keptText(it.text, fields)) },
      Modifier.fillMaxWidth().heightIn(min = 44.dp).background(tray, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp).testTag(tag).semantics { contentDescription = label },
      textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
      cursorBrush = SolidColor(colors.onSurface),
      interactionSource = source,
    )
    if (fields.isNotEmpty()) {
      val hint = stringResource(R.string.card_add_data_hint)
      Row(Modifier.semantics { contentDescription = hint }) { ValueChip(stringResource(R.string.card_add_data), picking) { picking = !picking } }
      Disclosure(picking) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          fields.forEach { f ->
            ValueChip(f.title, false) {
              val (text, cursor) = withField(field.text, field.selection.start, f)
              field = TextFieldValue(text, TextRange(cursor))
              onChange(keptText(text, fields))
              picking = false
            }
          }
        }
      }
    }
  }
}
