package dev.medra.app.ui.profile

import androidx.annotation.StringRes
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.data.Preference
import dev.medra.app.ui.actions.ActionButton
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.feedback.scrollIndicator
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

/** The person's profile: who they are and how they like answers, read by every agent. A preference opens in place to change. */
@Composable
fun ProfileScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
  val viewModel: ProfileViewModel = viewModel { ProfileViewModel() }
  val state by viewModel.state.collectAsStateWithLifecycle()
  ProfileContent(state, onBack, viewModel::toggle, viewModel::choose, viewModel::save, modifier)
}

@Composable
fun ProfileContent(
  state: ProfileState,
  onBack: () -> Unit,
  onToggle: (String) -> Unit,
  onChoose: (String, String?) -> Unit,
  onSave: suspend (String, String?) -> Boolean,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val scroll = rememberScrollState()
  Column(modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val back = stringResource(R.string.back)
    Box(Modifier.padding(top = 8.dp).size(48.dp).pressTone(RoundedCornerShape(24.dp), onClick = onBack).semantics { contentDescription = back }, contentAlignment = Alignment.Center) {
      lucide("arrow-left")?.let { Icon(it, null, Modifier.size(22.dp), tint = colors.onSurface) }
    }
    Text(stringResource(R.string.profile_title), Modifier.padding(start = 8.dp, top = 8.dp), style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.profile_hint), Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    val listing = state.listing
    if (listing == null) {
      if (!state.loading) EmptyState(stringResource(R.string.profile_unreachable), icon = "cloud-off")
      return@Column
    }
    for ((group, prefs) in grouped(listing.preferences)) {
      Text(stringResource(groupTitle(group)), Modifier.padding(start = 8.dp, top = 12.dp, bottom = 2.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
      Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (pref in prefs) {
          PreferenceRow(
            pref,
            open = state.open == pref.id,
            failed = state.failed == pref.id,
            onToggle = { onToggle(pref.id) },
            onChoose = { onChoose(pref.id, it) },
            onSave = { onSave(pref.id, it) },
          )
        }
      }
    }
    Text(stringResource(R.string.profile_told), Modifier.padding(start = 8.dp, top = 16.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
    Text(
      listing.prompt.ifBlank { stringResource(R.string.profile_told_empty) },
      Modifier.padding(horizontal = 8.dp).testTag("profile-told"),
      style = MaterialTheme.typography.bodySmall,
      color = colors.onSurfaceVariant,
    )
    Box(Modifier.heightIn(min = 24.dp))
  }
}

/** The groups the screen shows: what the person is (their own words), then how they like answers (choices). */
enum class ProfileGroup { You, Answers }

fun groupOf(pref: Preference): ProfileGroup = if (pref.kind == "choice") ProfileGroup.Answers else ProfileGroup.You

fun grouped(prefs: List<Preference>): List<Pair<ProfileGroup, List<Preference>>> =
  ProfileGroup.entries.map { g -> g to prefs.filter { groupOf(it) == g } }.filter { it.second.isNotEmpty() }

private fun groupTitle(group: ProfileGroup) =
  when (group) {
    ProfileGroup.You -> R.string.profile_group_you
    ProfileGroup.Answers -> R.string.profile_group_answers
  }

/** The name of each preference the app knows, by id. One the server adds later is shown by its id. */
@StringRes
fun titleOf(id: String): Int? =
  when (id) {
    "name" -> R.string.profile_name
    "address" -> R.string.profile_address
    "language" -> R.string.profile_language
    "tone" -> R.string.profile_tone
    "length" -> R.string.profile_length
    "visual" -> R.string.profile_visual
    "directness" -> R.string.profile_directness
    "more" -> R.string.profile_more
    else -> null
  }

@StringRes
fun hintOf(id: String): Int? =
  when (id) {
    "name" -> R.string.profile_name_hint
    "address" -> R.string.profile_address_hint
    "language" -> R.string.profile_language_hint
    "more" -> R.string.profile_more_hint
    else -> null
  }

/** The words for each choice the app knows, by preference and choice. */
@StringRes
fun choiceOf(id: String, choice: String): Int? =
  when ("$id.$choice") {
    "tone.warm" -> R.string.profile_tone_warm
    "tone.calm" -> R.string.profile_tone_calm
    "tone.playful" -> R.string.profile_tone_playful
    "tone.formal" -> R.string.profile_tone_formal
    "length.short" -> R.string.profile_length_short
    "length.medium" -> R.string.profile_length_medium
    "length.long" -> R.string.profile_length_long
    "visual.words" -> R.string.profile_visual_words
    "visual.mixed" -> R.string.profile_visual_mixed
    "visual.visual" -> R.string.profile_visual_visual
    "directness.direct" -> R.string.profile_directness_direct
    "directness.balanced" -> R.string.profile_directness_balanced
    "directness.gentle" -> R.string.profile_directness_gentle
    else -> null
  }

@Composable
private fun choiceText(id: String, choice: String): String = choiceOf(id, choice)?.let { stringResource(it) } ?: choice

/** The value as the row shows it: the person's words, a choice in words, or "Not set"; a learned one says so. */
@Composable
private fun shown(pref: Preference): String? {
  val value = pref.value ?: return null
  val text = if (pref.kind == "choice") choiceText(pref.id, value) else value
  return if (pref.source == "learned") stringResource(R.string.profile_learned, text) else text
}

/** One preference: its name and value; open, its choices or a tray to write in. */
@Composable
private fun PreferenceRow(pref: Preference, open: Boolean, failed: Boolean, onToggle: () -> Unit, onChoose: (String?) -> Unit, onSave: suspend (String?) -> Boolean) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val t = LocalOpenMotion.current.timeline(motion)
  Column(Modifier.fillMaxWidth().animateContentSize(if (open) motion.open() else motion.close()).testTag("pref:${pref.id}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onToggle).padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(titleOf(pref.id)?.let { stringResource(it) } ?: pref.id, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
        val value = shown(pref)
        Text(
          value ?: stringResource(R.string.profile_unsaid),
          Modifier.testTag("value:${pref.id}"),
          style = MaterialTheme.typography.bodyMedium,
          color = if (value == null) colors.onSurfaceVariant.copy(alpha = 0.7f) else colors.onSurfaceVariant,
          maxLines = if (open) 1 else 3,
        )
      }
      lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
    }
    AnimatedVisibility(open, enter = fadeIn(tween(t.contentOpen, t.contentDelay, MedraEase)), exit = fadeOut(tween(t.contentLeave, easing = MedraEase))) {
      Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (pref.kind == "choice") {
          Option(stringResource(R.string.profile_none), chosen = pref.value == null, tag = "none:${pref.id}") { onChoose(null) }
          for (choice in pref.choices) Option(choiceText(pref.id, choice), chosen = pref.value == choice, tag = "option:${pref.id}:$choice") { onChoose(choice) }
        } else {
          TextEditor(pref, onSave, onToggle)
        }
        if (failed) Meta(stringResource(R.string.profile_not_saved), Modifier.padding(start = 12.dp), color = colors.error)
      }
    }
  }
}

/** A choice: chosen is the fill tone (docs/DESIGN.md), the rest sit on a surface tone. */
@Composable
private fun Option(title: String, chosen: Boolean, tag: String, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val ground by animateColorAsState(if (chosen) colors.primary else colors.surfaceContainer, motion.press(), label = "choice tone")
  val ink by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurface, motion.press(), label = "choice ink")
  Box(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).background(ground).semantics { selected = chosen }
      .pressTone(RoundedCornerShape(16.dp), role = Role.RadioButton, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp).testTag(tag),
    contentAlignment = Alignment.CenterStart,
  ) {
    Text(title, style = MaterialTheme.typography.bodyLarge, color = ink)
  }
}

/**
 * The person's words in a tray (elastic-ui: a field is a tray, no line at rest), with Save and Cancel. Empty forgets it.
 * While the keyboard comes up, the tray and its buttons are scrolled into view above it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TextEditor(pref: Preference, onSave: suspend (String?) -> Boolean, onClose: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  var text by remember(pref.value) { mutableStateOf(pref.value.orEmpty()) }
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val tray by animateColorAsState(if (focused) colors.surfaceContainerHigh else colors.surfaceContainer, LocalMotion.current.press(), label = "tray")
  val focus = remember { FocusRequester() }
  LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
  val title = titleOf(pref.id)?.let { stringResource(it) } ?: pref.id
  val limit = pref.maxChars ?: Int.MAX_VALUE
  val seen = remember { BringIntoViewRequester() }
  val keyboard = WindowInsets.ime.getBottom(LocalDensity.current)
  LaunchedEffect(keyboard) { if (keyboard > 0) runCatching { seen.bringIntoView() } }
  Column(Modifier.fillMaxWidth().bringIntoViewRequester(seen), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    BasicTextField(
      text,
      { new -> text = (if (pref.multiline) new else new.replace("\n", " ")).take(limit) },
      Modifier.fillMaxWidth().heightIn(min = if (pref.multiline) 96.dp else 44.dp).background(tray, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp)
        .focusRequester(focus).testTag("field:${pref.id}").semantics { contentDescription = title },
      textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
      cursorBrush = SolidColor(colors.onSurface),
      singleLine = !pref.multiline,
      interactionSource = source,
    )
    hintOf(pref.id)?.let { Meta(stringResource(it), Modifier.padding(start = 6.dp)) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      ActionButton(
        label = stringResource(R.string.profile_save),
        workingLabel = stringResource(R.string.profile_saving),
        doneLabel = stringResource(R.string.profile_saved),
        errorLabel = stringResource(R.string.profile_not_saved),
        icon = "check",
        modifier = Modifier.testTag("save:${pref.id}"),
        action = { onSave(text.trim().ifEmpty { null }) },
      )
      MedraButton(onClick = onClose, label = stringResource(R.string.cancel), variant = ButtonVariant.Ghost)
    }
  }
}
