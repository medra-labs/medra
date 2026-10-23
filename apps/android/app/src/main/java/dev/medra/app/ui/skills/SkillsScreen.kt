package dev.medra.app.ui.skills

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.Agent
import dev.medra.app.data.Skill
import dev.medra.app.data.SkillsClient
import dev.medra.app.ui.actions.ActionButton
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.ConfirmButton
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.components.PickerSearch
import dev.medra.app.ui.components.PickerSearchField
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.EmptyState
import dev.medra.app.ui.render.toneColor

/** How the skills screens behave, without touching code. */
data class SkillsSettings(
  /** From how many skills the list has a search field over it. */
  val searchFrom: Int = 6,
  /** How tall the field for a skill's guide is at least, so a long guide reads as a page. */
  val guideMinHeightDp: Int = 240,
)

/**
 * Ajustes → Habilidades: every skill the agents can have, what it does, whose it is and who has it. A search finds one by
 * its name and what it does once the list grows. A row opens the skill to read and edit; "Nueva habilidad" writes one.
 */
@Composable
fun SkillsScreen(onBack: () -> Unit, onOpen: (String) -> Unit, onNew: () -> Unit, modifier: Modifier = Modifier) {
  val viewModel: SkillsViewModel = viewModel { SkillsViewModel() }
  val state by viewModel.state.collectAsStateWithLifecycle()
  // Back from a skill that was saved or deleted, the list says what the server has now.
  LifecycleResumeEffect(Unit) {
    viewModel.load()
    onPauseOrDispose {}
  }
  SkillsList(state, onBack, onOpen, onNew, modifier)
}

@Composable
internal fun SkillsList(state: SkillsState, onBack: () -> Unit, onOpen: (String) -> Unit, onNew: () -> Unit, modifier: Modifier = Modifier, settings: SkillsSettings = SkillsSettings()) {
  val colors = MaterialTheme.colorScheme
  val scroll = rememberScrollState()
  var query by rememberSaveable { mutableStateOf("") }
  Column(modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Header(onBack)
    Text(stringResource(R.string.skills_title), Modifier.padding(start = 8.dp, top = 4.dp), style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.skills_hint), Modifier.padding(start = 8.dp, end = 8.dp, bottom = 4.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    MedraButton(onClick = onNew, label = stringResource(R.string.skill_new), icon = "plus", variant = ButtonVariant.Tonal, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp).testTag("skill-new"))
    val skills = state.skills
    when {
      skills == null && !state.loading -> EmptyState(stringResource(R.string.skills_unreachable), icon = "cloud-off")
      skills != null && skills.isEmpty() -> EmptyState(stringResource(R.string.skills_empty), icon = "book-open", description = stringResource(R.string.skills_empty_hint))
      skills != null -> {
        if (skills.size >= settings.searchFrom) {
          PickerSearchField(query, { query = it }, stringResource(R.string.skills_search), "skills-search", Modifier.padding(horizontal = 4.dp))
        }
        val shown = PickerSearch.filterBy(query, skills) { listOf(SkillsClient.title(it.name), it.name, it.description) }
        if (shown.isEmpty()) {
          Meta(stringResource(R.string.picker_nothing, query.trim()), Modifier.padding(start = 8.dp, top = 8.dp))
        } else {
          Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(6.dp)) {
            shown.forEach { SkillRow(it, state.agents, onOpen) }
          }
        }
      }
    }
    Box(Modifier.padding(bottom = 24.dp))
  }
}

@Composable
private fun Header(onBack: () -> Unit) {
  val back = stringResource(R.string.back)
  Box(Modifier.padding(top = 8.dp).size(48.dp).pressTone(RoundedCornerShape(24.dp), onClick = onBack).semantics { contentDescription = back }, contentAlignment = Alignment.Center) {
    lucide("arrow-left")?.let { Icon(it, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurface) }
  }
}

@Composable
private fun SkillRow(skill: Skill, agents: Map<String, Agent>, onOpen: (String) -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button) { onOpen(skill.name) }
      .padding(horizontal = 12.dp, vertical = 10.dp).testTag("skill-${skill.name}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      FadingText(SkillsClient.title(skill.name), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
      Text(skill.description, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 2)
      Meta(listOf(originText(skill), holdersText(skill, agents)).joinToString(" · "))
    }
    lucide("chevron-right")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.outline) }
  }
}

/** Whose a skill is: one that comes with Medra, one the person changed, or one of their own. */
@Composable
internal fun originText(skill: Skill): String =
  stringResource(
    when {
      skill.edited -> R.string.skill_origin_edited
      skill.shipped -> R.string.skill_origin_shipped
      else -> R.string.skill_origin_own
    },
  )

/** Which of the person's agents have it, by name. */
@Composable
internal fun holdersText(skill: Skill, agents: Map<String, Agent>): String {
  val names = skill.agents.map { agents[it]?.name ?: it }
  return if (names.isEmpty()) stringResource(R.string.skill_holders_none) else stringResource(R.string.skill_holders, names.joinToString(", "))
}

/**
 * One skill to read and change, or a new one ([name] null): what it does and its guide, each in a tray, Save and, for one
 * that exists, a delete that asks in its own square. A shipped skill says that saving keeps the person's own copy.
 */
@Composable
fun SkillPageScreen(name: String?, onBack: () -> Unit, modifier: Modifier = Modifier) {
  val viewModel: SkillPageViewModel = viewModel(key = "skill:${name.orEmpty()}") { SkillPageViewModel(name) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  SkillPage(state, isNew = name == null, onBack = onBack, onSave = viewModel::save, onDelete = { viewModel.archive().also { if (it) onBack() } }, modifier = modifier)
}

@Composable
internal fun SkillPage(
  state: SkillPageState,
  isNew: Boolean,
  onBack: () -> Unit,
  onSave: suspend (String, String, String) -> Boolean,
  onDelete: suspend () -> Boolean,
  modifier: Modifier = Modifier,
  settings: SkillsSettings = SkillsSettings(),
) {
  val colors = MaterialTheme.colorScheme
  val scroll = rememberScrollState()
  val skill = state.skill
  Column(modifier.fillMaxSize().imePadding().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Header(onBack)
    if (!isNew && skill == null) {
      if (!state.loading) EmptyState(stringResource(R.string.skill_missing), icon = "book-open")
      return@Column
    }
    // The fields start from the skill as read; a new one starts empty.
    var typedName by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable(skill?.name) { mutableStateOf(skill?.description.orEmpty()) }
    var body by rememberSaveable(skill?.name) { mutableStateOf(skill?.body.orEmpty()) }
    Text(if (skill != null) SkillsClient.title(skill.name) else stringResource(R.string.skill_new), Modifier.padding(start = 8.dp, top = 4.dp), style = MaterialTheme.typography.headlineMedium)
    if (skill != null) {
      Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Meta(originText(skill))
        if (skill.shipped && !skill.own) Meta(stringResource(R.string.skill_copy_note))
      }
    } else {
      SkillField(stringResource(R.string.skill_name), typedName, { typedName = it }, "skill-name", singleLine = true)
      val key = SkillsClient.nameOf(typedName)
      if (key.isNotEmpty()) Meta(stringResource(R.string.skill_kept_as, key), Modifier.padding(start = 12.dp))
    }
    SkillField(stringResource(R.string.skill_description), description, { description = it.replace("\n", " ") }, "skill-description")
    SkillField(stringResource(R.string.skill_body), body, { body = it }, "skill-body", minHeight = settings.guideMinHeightDp)
    state.problem?.let { Meta(problemText(it, state.refused), Modifier.padding(start = 8.dp), color = toneColor(Tone.Danger)) }
    val changed = skill == null || description.trim() != skill.description || body.trim() != skill.body.orEmpty().trim()
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      ActionButton(
        label = stringResource(R.string.memory_line_save),
        workingLabel = stringResource(R.string.memory_line_saving),
        doneLabel = stringResource(R.string.memory_line_saved),
        errorLabel = stringResource(R.string.memory_line_failed),
        icon = "check",
        enabled = changed,
        modifier = Modifier.testTag("skill-save"),
        action = { onSave(typedName, description, body) },
      )
      if (skill != null) {
        Box(Modifier.weight(1f))
        ConfirmButton(
          label = stringResource(R.string.delete),
          confirmLabel = stringResource(R.string.delete),
          cancelLabel = stringResource(R.string.keep),
          modifier = Modifier.testTag("skill-delete"),
          action = onDelete,
        )
      }
    }
    Box(Modifier.padding(bottom = 24.dp))
  }
}

@Composable
private fun problemText(problem: SkillProblem, refused: String?): String =
  when (problem) {
    SkillProblem.NoName -> stringResource(R.string.skill_problem_name)
    SkillProblem.Empty -> stringResource(R.string.skill_problem_empty)
    SkillProblem.Refused -> refused?.let { stringResource(R.string.skill_problem_refused, it) } ?: stringResource(R.string.skill_problem_refused_plain)
    SkillProblem.Unreachable -> stringResource(R.string.memory_problem_unreachable)
  }

/** A field as a tray: a tone off what it sits on and no line at rest, a tone deeper while it is written in (DESIGN.md). */
@Composable
private fun SkillField(label: String, value: String, onValue: (String) -> Unit, tag: String, singleLine: Boolean = false, minHeight: Int = 48) {
  val colors = MaterialTheme.colorScheme
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val tray by animateColorAsState(if (focused) colors.surfaceContainerHigh else colors.surfaceContainer, LocalMotion.current.press(), label = "tray")
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(label, Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
    BasicTextField(
      value,
      onValue,
      Modifier.fillMaxWidth().heightIn(min = minHeight.dp).background(tray, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp).testTag(tag).semantics { contentDescription = label },
      singleLine = singleLine,
      textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
      cursorBrush = SolidColor(colors.onSurface),
      keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
      interactionSource = source,
    )
  }
}
