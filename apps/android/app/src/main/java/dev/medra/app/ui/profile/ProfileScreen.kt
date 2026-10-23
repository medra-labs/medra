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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.data.Preference
import dev.medra.app.settings.PersonalizationSettings
import dev.medra.app.ui.actions.ActionButton
import dev.medra.app.ui.actions.ActionSize
import dev.medra.app.ui.actions.ActionVariant
import dev.medra.app.ui.actions.ButtonSize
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
import dev.medra.app.ui.components.PickerItem
import dev.medra.app.ui.components.PickerSearch
import dev.medra.app.ui.components.SearchPicker
import java.util.Locale

/**
 * Personalization: how Medra talks to the person, read by every agent (docs/DECISIONS.md, "Personalization and one settings
 * screen with everything"). A base style one tap away, who they are, their own two texts, and how they like answers. A
 * preference opens in place to change; what the screen shows is what the server stored.
 */
@Composable
fun ProfileScreen(onBack: () -> Unit, modifier: Modifier = Modifier, onKnown: () -> Unit = {}, settings: PersonalizationSettings = PersonalizationSettings()) {
  val viewModel: ProfileViewModel = viewModel { ProfileViewModel() }
  val state by viewModel.state.collectAsStateWithLifecycle()
  ProfileContent(state, onBack, viewModel::toggle, viewModel::choose, viewModel::save, modifier, onKnown, settings)
}

@Composable
fun ProfileContent(
  state: ProfileState,
  onBack: () -> Unit,
  onToggle: (String) -> Unit,
  onChoose: (String, String?) -> Unit,
  onSave: suspend (String, String?) -> Boolean,
  modifier: Modifier = Modifier,
  onKnown: () -> Unit = {},
  settings: PersonalizationSettings = PersonalizationSettings(),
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
    for ((section, prefs) in sectionsOf(listing.preferences, settings)) {
      Text(sectionTitle(section)?.let { stringResource(it) } ?: section, Modifier.padding(start = 8.dp, top = 12.dp, bottom = 2.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
      Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (pref in prefs) {
          if (pref.id == settings.stylePreference && pref.kind == "choice") {
            StyleChoices(pref, failed = state.failed == pref.id, onChoose = { onChoose(pref.id, it) })
          } else {
            PreferenceRow(
              pref,
              open = state.open == pref.id,
              failed = state.failed == pref.id,
              languages = if (pref.id == settings.languagePreference) languageList(pref.value, settings) else null,
              onToggle = { onToggle(pref.id) },
              onChoose = { onChoose(pref.id, it) },
              onSave = { onSave(pref.id, it) },
            )
          }
        }
      }
    }
    // What Medra keeps about the person besides this: the notes, one tap away.
    Column(Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(6.dp)) {
      Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onKnown).padding(horizontal = 12.dp).testTag("profile-known"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        lucide("notebook-text")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
        Text(stringResource(R.string.memory_title), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        lucide("chevron-right")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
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

/**
 * The sections the screen shows, in the settings' order, each with the server's preferences it names; a preference the
 * server has and no section names goes in the last one, so a new one still shows. An empty section is left out.
 */
fun sectionsOf(prefs: List<Preference>, settings: PersonalizationSettings = PersonalizationSettings()): List<Pair<String, List<Preference>>> {
  val byId = prefs.associateBy { it.id }
  val named = settings.sections.flatMap { it.preferences }.toSet()
  val rest = prefs.filter { it.id !in named }
  return settings.sections.mapIndexed { i, section ->
    section.id to (section.preferences.mapNotNull { byId[it] } + if (i == settings.sections.lastIndex) rest else emptyList())
  }.filter { it.second.isNotEmpty() }
}

/** A language as the picker shows it: its [name] in its own language (what is kept and told to the agents) and its names in other languages, which the search also finds. */
data class LanguageChoice(val code: String, val name: String, val otherNames: List<String>)

private fun ownName(code: String): String {
  val locale = Locale.forLanguageTag(code)
  return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
}

/**
 * Every language the picker offers: the settings' own first, then (with allLanguages) every other the system can name in
 * its own language, in alphabetical order. A language set before that is not among them comes first, as it was written.
 */
fun languageList(current: String?, settings: PersonalizationSettings = PersonalizationSettings()): List<LanguageChoice> {
  fun choice(code: String) =
    LanguageChoice(code, ownName(code), settings.searchNamesIn.map { Locale.forLanguageTag(code).getDisplayLanguage(Locale.forLanguageTag(it)) }.distinct())
  val first = settings.languages.map { choice(it.code) }
  val rest =
    if (!settings.allLanguages) emptyList()
    else Locale.getISOLanguages().asSequence().filter { code -> settings.languages.none { it.code == code } }.map(::choice)
      .filter { it.name.isNotBlank() && !it.name.equals(it.code, ignoreCase = true) && namedInItself(it.code) }
      .distinctBy { it.name.lowercase() }.sortedBy { PickerSearch.fold(it.name) }.toList()
  val all = (first + rest).distinctBy { it.name.lowercase() }
  return if (current.isNullOrBlank() || all.any { isLanguage(it, current) }) all else listOf(LanguageChoice("", current.trim(), emptyList())) + all
}

/**
 * Whether the system has a name for [code] in that language itself. Without one it falls back to the name in another
 * language ("Alto alemán antiguo"), which would offer a language under a name that is not its own.
 */
private fun namedInItself(code: String): Boolean {
  val locale = Locale.forLanguageTag(code)
  val own = locale.getDisplayLanguage(locale)
  val fallbacks = listOf(Locale.ENGLISH, Locale.getDefault()).filter { it.language != code }.map { locale.getDisplayLanguage(it) }
  return own !in fallbacks
}

/** The names the language list offers, in order. */
fun languageChoices(current: String?, settings: PersonalizationSettings = PersonalizationSettings()): List<String> = languageList(current, settings).map { it.name }

/** "español" set before the list existed is the list's "Español". */
fun sameLanguage(a: String?, b: String?): Boolean = a != null && b != null && a.trim().equals(b.trim(), ignoreCase = true)

/**
 * Whether a kept [value] names [choice]. The phone keeps a language's own name ("Español"), and the server or an agent may
 * have written its code ("es", "es-ES") or its name in another language ("Spanish"): every way of writing it is the same
 * language, so the picker marks it and the row shows its own name.
 */
fun isLanguage(choice: LanguageChoice, value: String?): Boolean {
  val v = value?.trim().orEmpty()
  if (v.isEmpty()) return false
  if (sameLanguage(choice.name, v) || choice.otherNames.any { sameLanguage(it, v) }) return true
  val tag = v.replace('_', '-')
  return choice.code.isNotEmpty() && Regex("^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*$").matches(tag) &&
    Locale.forLanguageTag(tag).language.equals(choice.code, ignoreCase = true)
}

/** The language a kept [value] names, by its own name, from [languages]; the value as it is when none matches. */
fun languageShown(value: String, languages: List<LanguageChoice>): String = languages.firstOrNull { isLanguage(it, value) }?.name ?: value

@StringRes
private fun sectionTitle(id: String): Int? =
  when (id) {
    "style" -> R.string.profile_group_style
    "you" -> R.string.profile_group_you
    "answers" -> R.string.profile_group_answers
    else -> null
  }

/** The name of each preference the app knows, by id. One the server adds later is shown by its id. */
@StringRes
fun titleOf(id: String): Int? =
  when (id) {
    "name" -> R.string.profile_name
    "address" -> R.string.profile_address
    "language" -> R.string.profile_language
    "style" -> R.string.profile_style
    "length" -> R.string.profile_length
    "visual" -> R.string.profile_visual
    "about" -> R.string.profile_about
    "answers" -> R.string.profile_answers
    else -> null
  }

@StringRes
fun hintOf(id: String): Int? =
  when (id) {
    "name" -> R.string.profile_name_hint
    "address" -> R.string.profile_address_hint
    "language" -> R.string.profile_language_hint
    "about" -> R.string.profile_about_hint
    "answers" -> R.string.profile_answers_hint
    else -> null
  }

/** The words for each choice the app knows, by preference and choice. */
@StringRes
fun choiceOf(id: String, choice: String): Int? =
  when ("$id.$choice") {
    "style.warm" -> R.string.profile_style_warm
    "style.professional" -> R.string.profile_style_professional
    "style.direct" -> R.string.profile_style_direct
    "style.explanatory" -> R.string.profile_style_explanatory
    "style.playful" -> R.string.profile_style_playful
    "length.short" -> R.string.profile_length_short
    "length.medium" -> R.string.profile_length_medium
    "length.long" -> R.string.profile_length_long
    "visual.words" -> R.string.profile_visual_words
    "visual.mixed" -> R.string.profile_visual_mixed
    "visual.visual" -> R.string.profile_visual_visual
    else -> null
  }

/** A line under a style, saying what it does. */
@StringRes
fun styleHintOf(choice: String?): Int? =
  when (choice) {
    null -> R.string.profile_style_default_hint
    "warm" -> R.string.profile_style_warm_hint
    "professional" -> R.string.profile_style_professional_hint
    "direct" -> R.string.profile_style_direct_hint
    "explanatory" -> R.string.profile_style_explanatory_hint
    "playful" -> R.string.profile_style_playful_hint
    else -> null
  }

@Composable
private fun choiceText(id: String, choice: String): String = choiceOf(id, choice)?.let { stringResource(it) } ?: choice

/** The value as the row shows it: the person's words, a choice in words, or "Not set"; a learned one says so. */
@Composable
private fun shown(pref: Preference, languages: List<LanguageChoice>? = null): String? {
  val value = pref.value ?: return null
  val text = if (pref.kind == "choice") choiceText(pref.id, value) else if (languages != null) languageShown(value, languages) else value
  return if (pref.source == "learned") stringResource(R.string.profile_learned, text) else text
}

/** The base style: every choice in sight, with a line that says what it does; "Por defecto" says nothing to the agents. */
@Composable
private fun StyleChoices(pref: Preference, failed: Boolean, onChoose: (String?) -> Unit) {
  val colors = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth().padding(2.dp).testTag("pref:${pref.id}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Option(stringResource(R.string.profile_style_default), chosen = pref.value == null, tag = "none:${pref.id}", hint = stringResource(R.string.profile_style_default_hint)) { onChoose(null) }
    for (choice in pref.choices) {
      Option(choiceText(pref.id, choice), chosen = pref.value == choice, tag = "option:${pref.id}:$choice", hint = styleHintOf(choice)?.let { stringResource(it) }) { onChoose(choice) }
    }
    if (pref.source == "learned") Meta(stringResource(R.string.profile_learned, shown(pref).orEmpty()), Modifier.padding(start = 12.dp))
    if (failed) Meta(stringResource(R.string.profile_not_saved), Modifier.padding(start = 12.dp), color = colors.error)
  }
}

/** One preference: its name and value; open, its choices, the languages, or a tray to write in. */
@Composable
private fun PreferenceRow(
  pref: Preference,
  open: Boolean,
  failed: Boolean,
  languages: List<LanguageChoice>?,
  onToggle: () -> Unit,
  onChoose: (String?) -> Unit,
  onSave: suspend (String?) -> Boolean,
) {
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
        val value = shown(pref, languages) ?: if (languages != null) stringResource(R.string.profile_language_auto) else null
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
        when {
          languages != null -> {
            Option(stringResource(R.string.profile_language_auto), chosen = pref.value == null, tag = "none:${pref.id}", hint = stringResource(R.string.profile_language_auto_hint)) { onChoose(null) }
            LanguagePicker(pref.value, languages, onChoose)
          }
          pref.kind == "choice" -> {
            Option(stringResource(R.string.profile_none), chosen = pref.value == null, tag = "none:${pref.id}") { onChoose(null) }
            for (choice in pref.choices) Option(choiceText(pref.id, choice), chosen = pref.value == choice, tag = "option:${pref.id}:$choice") { onChoose(choice) }
          }
          else -> TextEditor(pref, onSave, onToggle)
        }
        if (failed) Meta(stringResource(R.string.profile_not_saved), Modifier.padding(start = 12.dp), color = colors.error)
      }
    }
  }
}

/** The languages, in a picker with a search that finds each by its own name and by its name in Spanish and English. */
@Composable
private fun LanguagePicker(value: String?, languages: List<LanguageChoice>, onChoose: (String?) -> Unit) {
  var query by rememberSaveable { mutableStateOf("") }
  var open by rememberSaveable { mutableStateOf(false) }
  val chosen = languages.firstOrNull { isLanguage(it, value) }
  // Under each language, its name in the language the phone shows, when that is another.
  val shown = LocalConfiguration.current.locales[0]
  val items =
    remember(languages, shown) {
      languages.map { language ->
        val here = if (language.code.isEmpty()) null else Locale.forLanguageTag(language.code).getDisplayLanguage(shown)
        PickerItem("language:${language.name}", language.name, here?.takeUnless { it.equals(language.name, ignoreCase = true) }, language.otherNames)
      }
    }
  SearchPicker(
    label = stringResource(R.string.profile_language_pick),
    items = PickerSearch.filter(query, items),
    chosen = chosen?.let { "language:${it.name}" },
    chosenTitle = chosen?.name,
    query = query,
    onQuery = { query = it },
    open = open,
    onOpen = { open = it },
    onPick = { key ->
      onChoose(key.removePrefix("language:"))
      open = false
      query = ""
    },
    placeholder = stringResource(R.string.profile_language_choose),
    tag = "languages",
  )
}

/** A choice: chosen is the fill tone (docs/DESIGN.md), the rest sit on a surface tone; a style says what it does under its name. */
@Composable
internal fun Option(title: String, chosen: Boolean, tag: String, hint: String? = null, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val ground by animateColorAsState(if (chosen) colors.primary else colors.surfaceContainer, motion.press(), label = "choice tone")
  val ink by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurface, motion.press(), label = "choice ink")
  Column(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).background(ground).semantics { selected = chosen }
      .pressTone(RoundedCornerShape(16.dp), role = Role.RadioButton, onClick = onClick).padding(horizontal = 14.dp, vertical = if (hint != null) 10.dp else 12.dp).testTag(tag),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(title, style = MaterialTheme.typography.bodyLarge, color = ink)
    if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = 0.75f))
  }
}

/**
 * The person's words in a tray (elastic-ui: a field is a tray, no line at rest), with a check that keeps them and an x that
 * leaves them as they were, each named for TalkBack. Empty forgets it. A long text counts its characters against the limit.
 * While the keyboard comes up, the tray and its buttons are scrolled into view above it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TextEditor(pref: Preference, onSave: suspend (String?) -> Boolean, onClose: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  // The cursor starts at the end of what is there, so a change starts where a person expects.
  var field by remember(pref.value) { mutableStateOf(pref.value.orEmpty().let { TextFieldValue(it, TextRange(it.length)) }) }
  val text = field.text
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
      field,
      { new -> field = new.copy(text = (if (pref.multiline) new.text else new.text.replace("\n", " ")).take(limit)) },
      Modifier.fillMaxWidth().heightIn(min = if (pref.multiline) 120.dp else 44.dp).background(tray, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp)
        .focusRequester(focus).testTag("field:${pref.id}").semantics { contentDescription = title },
      textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
      cursorBrush = SolidColor(colors.onSurface),
      singleLine = !pref.multiline,
      interactionSource = source,
    )
    hintOf(pref.id)?.let { Meta(stringResource(it), Modifier.padding(start = 6.dp)) }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
      if (pref.multiline && pref.maxChars != null) Meta(stringResource(R.string.profile_count, text.length, limit), Modifier.padding(start = 6.dp).testTag("count:${pref.id}"))
      Spacer(Modifier.weight(1f))
      MedraButton(onClick = onClose, icon = "x", description = stringResource(R.string.cancel), variant = ButtonVariant.Ghost, size = ButtonSize.Icon, modifier = Modifier.testTag("cancel:${pref.id}"))
      ActionButton(
        label = stringResource(R.string.profile_save),
        workingLabel = stringResource(R.string.profile_saving),
        doneLabel = stringResource(R.string.profile_saved),
        errorLabel = stringResource(R.string.profile_not_saved),
        icon = "check",
        size = ActionSize.Icon,
        variant = ActionVariant.Solid,
        modifier = Modifier.testTag("save:${pref.id}"),
        action = { onSave(text.trim().ifEmpty { null }) },
      )
    }
  }
}
