package dev.medra.app.ui.settings

import dev.medra.app.ui.home.keyboardHeight
import dev.medra.app.ui.actions.TopBack
import dev.medra.app.ui.actions.TopBackScreen
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.ui.components.TitleWithNote
import dev.medra.app.data.ServerSetting
import dev.medra.app.ui.actions.ActionButton
import dev.medra.app.ui.actions.ActionSize
import dev.medra.app.ui.actions.EditorHeader
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.MedraSwitch
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.fields.SearchMorph
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.LocalOpenMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.close
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.timeline
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.EmptyState
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * Avanzado: every setting of the person's server with what it is for and its value now. A simple one (a switch, a number,
 * a short text, a choice) changes here, in place; the rest say why they are changed on the server. [focus] opens one,
 * found from the Ajustes search.
 */
@Composable
fun AdvancedScreen(onBack: () -> Unit, modifier: Modifier = Modifier, focus: String? = null) {
  val viewModel: AdvancedViewModel = viewModel { AdvancedViewModel(focus = focus) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  AdvancedContent(state, onBack, viewModel::toggle, viewModel::pick, viewModel::change, modifier, startQuery = focus?.let(::settingWords).orEmpty())
}

@Composable
fun AdvancedContent(
  state: AdvancedState,
  onBack: () -> Unit,
  onToggle: (String) -> Unit,
  onPick: (String, JsonElement) -> Unit,
  onChange: suspend (String, JsonElement) -> Boolean,
  modifier: Modifier = Modifier,
  startQuery: String = "",
) {
  val colors = MaterialTheme.colorScheme
  var query by rememberSaveable { mutableStateOf(startQuery) }
  val list = rememberLazyListState()
  val shown = state.settings.orEmpty().filter { matchesSetting(it, query) }
  LazyColumn(modifier.fillMaxSize().scrollIndicator(list).testTag("advanced-list"), state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
    item("head") {
      Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TopBack(TopBackScreen.Advanced, onBack, Modifier.padding(top = 8.dp))
        TitleWithNote(stringResource(R.string.settings_advanced_row), stringResource(R.string.advanced_hint), Modifier.padding(start = 8.dp, top = 8.dp))
        SearchMorph(query, { query = it }, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), label = stringResource(R.string.advanced_search))
      }
    }
    if (state.settings == null) {
      item("empty") { if (!state.loading) EmptyState(stringResource(R.string.advanced_unreachable), icon = "cloud-off") }
    } else if (shown.isEmpty()) {
      item("none") { EmptyState(stringResource(R.string.settings_search_none), icon = "search") }
    }
    items(shown, key = { it.name }) { setting ->
      // A group is the heading of the settings it holds, listed one by one after it.
      if (setting.kind == "group") {
        Text(setting.shown(), Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        return@items
      }
      ServerRow(
        setting,
        open = state.open == setting.name,
        failed = state.failed?.takeIf { it.first == setting.name }?.second,
        onToggle = { onToggle(setting.name) },
        onPick = { onPick(setting.name, it) },
        onChange = { onChange(setting.name, it) },
        modifier = Modifier.padding(horizontal = 16.dp),
      )
    }
    item("end") { Box(Modifier.heightIn(min = 24.dp)) }
  }
}

/**
 * One server setting: its name and its value; open, what it is for and the way to change it, or why it is changed elsewhere
 * (docs/DESIGN.md, "Settings and standard controls": the description shows once the row is open). A choice is the standard
 * [ChoiceSetting].
 */
@Composable
private fun ServerRow(
  setting: ServerSetting,
  open: Boolean,
  failed: String?,
  onToggle: () -> Unit,
  onPick: (JsonElement) -> Unit,
  onChange: suspend (JsonElement) -> Boolean,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val t = LocalOpenMotion.current.timeline(motion)
  val control = controlOf(setting)
  val value = if (setting.reason == "secret") stringResource(if (setting.set == true) R.string.advanced_secret_set else R.string.advanced_secret_unset) else shownValue(setting.value)
  if (control is SettingControl.Choice) {
    ChoiceSetting(
      setting.shown(),
      control.choices.map { SettingOption(it, it) },
      selected = inputOf(setting.value),
      onChoose = { choice -> if (choice != null) onPick(JsonPrimitive(choice)) },
      modifier = modifier.clip(RoundedCornerShape(18.dp)).background(colors.surfaceVariant).testTag("setting:${setting.name}"),
      unset = stringResource(R.string.advanced_no_value),
      valueTag = "value:${setting.name}",
      optionTag = { "choice:${setting.name}:$it" },
      open = open,
      onToggle = onToggle,
      below = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          if (setting.description.isNotBlank()) Text(setting.description, Modifier.padding(horizontal = 10.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
          if (setting.changed) {
            MedraButton(onClick = { onPick(JsonNull) }, icon = "rotate-ccw", label = stringResource(R.string.advanced_reset, shownValue(setting.base) ?: stringResource(R.string.advanced_no_value)), variant = ButtonVariant.Ghost, size = ButtonSize.Sm, modifier = Modifier.testTag("reset:${setting.name}"))
          }
          if (failed != null) Meta(failed.ifBlank { stringResource(R.string.profile_not_saved) }, Modifier.padding(start = 6.dp), color = colors.error)
        }
      },
    )
    return
  }
  Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.surfaceVariant).animateContentSize(if (open) motion.open() else motion.close()).testTag("setting:${setting.name}"),
  ) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = 56.dp).then(if (control is SettingControl.Switch) Modifier else Modifier.pressTone(RoundedCornerShape(18.dp), role = Role.Button, onClick = onToggle)).padding(horizontal = 14.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FadingText(setting.shown(), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
        if (control !is SettingControl.Switch) {
          FadingText(value ?: stringResource(R.string.advanced_no_value), Modifier.testTag("value:${setting.name}"), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        if (setting.changed) Meta(stringResource(R.string.advanced_changed_here))
      }
      when (control) {
        SettingControl.Switch -> {
          val name = setting.shown()
          MedraSwitch(isOn(setting.value), { onPick(JsonPrimitive(it)) }, Modifier.testTag("switch:${setting.name}").semantics { contentDescription = name })
        }
        is SettingControl.ReadOnly -> lucide("lock")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
        else -> lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
      }
    }
    if (open && setting.description.isNotBlank()) {
      Text(setting.description, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
    AnimatedVisibility(open, enter = fadeIn(tween(t.contentOpen, t.contentDelay, MedraEase)), exit = fadeOut(tween(t.contentLeave, easing = MedraEase))) {
      Column(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (control) {
          is SettingControl.Choice -> Unit
          is SettingControl.Field -> ValueEditor(setting, control.kind, onChange, onToggle)
          is SettingControl.ReadOnly -> Row(Modifier.padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(control.reason), Modifier.testTag("why:${setting.name}"), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
          }
          SettingControl.Switch -> Unit
        }
        if (setting.changed && control !is SettingControl.ReadOnly) {
          MedraButton(onClick = { onPick(JsonNull) }, icon = "rotate-ccw", label = stringResource(R.string.advanced_reset, shownValue(setting.base) ?: stringResource(R.string.advanced_no_value)), variant = ButtonVariant.Ghost, size = ButtonSize.Sm, modifier = Modifier.testTag("reset:${setting.name}"))
        }
        if (failed != null) Meta(failed.ifBlank { stringResource(R.string.profile_not_saved) }, Modifier.padding(start = 6.dp), color = colors.error)
      }
    }
    // A switch says why it was not kept even though it never opens.
    if (control is SettingControl.Switch && failed != null) Meta(failed.ifBlank { stringResource(R.string.profile_not_saved) }, Modifier.padding(start = 14.dp, bottom = 10.dp), color = colors.error)
  }
}

@OptIn(ExperimentalFoundationApi::class)
/** A tray for a number or a short text, with a check that keeps it and an x that leaves it, each named for TalkBack. */
@Composable
internal fun ValueEditor(setting: ServerSetting, kind: FieldKind, onChange: suspend (JsonElement) -> Boolean, onClose: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  // The cursor starts at the end of what is there, so a change starts where a person expects.
  var field by remember(setting.value) { mutableStateOf(inputOf(setting.value).let { TextFieldValue(it, TextRange(it.length)) }) }
  val text = field.text
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val tray by animateColorAsState(if (focused) colors.surfaceContainerHigh else colors.surfaceContainer, LocalMotion.current.press(), label = "tray")
  val focus = remember { FocusRequester() }
  LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
  val parsed = parsedInput(kind, text, setting.optional)
  val name = setting.shown()
  // While the keyboard comes up, the tray and its buttons are scrolled into view above it.
  val seen = remember { BringIntoViewRequester() }
  val keyboard = keyboardHeight()
  LaunchedEffect(keyboard) { if (keyboard > 0) runCatching { seen.bringIntoView() } }
  Column(Modifier.bringIntoViewRequester(seen), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    // Its header: the cross leaves the value as it was, the check keeps it (docs/DESIGN.md, every editor).
    EditorHeader(
      changed = parsed != null && text != inputOf(setting.value),
      onSave = { parsed != null && onChange(parsed) },
      onClose = onClose,
      tag = "editor:${setting.name}",
      saveTag = "save:${setting.name}",
      closeTag = "cancel:${setting.name}",
    )
    BasicTextField(
      field,
      { field = it.copy(text = it.text.replace("\n", " ")) },
      Modifier.fillMaxWidth().heightIn(min = 44.dp).background(tray, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp)
        .focusRequester(focus).testTag("field:${setting.name}").semantics { contentDescription = name },
      textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
      cursorBrush = SolidColor(colors.onSurface),
      singleLine = true,
      keyboardOptions = KeyboardOptions(keyboardType = if (kind == FieldKind.Text) KeyboardType.Text else if (kind == FieldKind.Number) KeyboardType.Number else KeyboardType.Decimal),
      interactionSource = source,
    )
    rangeOf(setting)?.let { Meta(it, Modifier.padding(start = 6.dp)) }
    if (parsed == null) Meta(stringResource(if (kind == FieldKind.Text) R.string.advanced_needs_text else R.string.advanced_needs_number), Modifier.padding(start = 6.dp), color = colors.error)
  }
}

/** The bounds a number takes, in a line, when the server says them. */
@Composable
private fun rangeOf(setting: ServerSetting): String? {
  val low = setting.ge ?: setting.gt
  val high = setting.le ?: setting.lt
  fun n(d: Double) = if (d == Math.floor(d)) d.toLong().toString() else d.toString()
  return when {
    low != null && high != null -> stringResource(R.string.advanced_between, n(low), n(high))
    low != null -> stringResource(if (setting.gt != null) R.string.advanced_more_than else R.string.advanced_at_least, n(low))
    high != null -> stringResource(R.string.advanced_at_most, n(high))
    else -> null
  }
}
