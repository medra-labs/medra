package dev.medra.app.ui.memory

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.core.os.ConfigurationCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.MemoryGroup
import dev.medra.app.data.MemoryNote
import dev.medra.app.data.NoteChange
import dev.medra.app.data.NoteLogEntry
import dev.medra.app.data.NoteRow
import dev.medra.app.ui.actions.ActionButton
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.ConfirmButton
import dev.medra.app.ui.actions.removalPlan
import dev.medra.app.settings.RemovalKind
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.agents.whenText
import dev.medra.app.ui.components.FadingText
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
import dev.medra.app.ui.render.toneColor

/** Opens a note of what Medra knows at a line (or the top, with null), from a card in a conversation. */
val LocalOpenNote = staticCompositionLocalOf<(String, Int?) -> Unit> { { _, _ -> } }

/** How much of the memory screens can be changed without touching code. */
data class MemorySettings(
  /** How many of a note's latest changes its page lists. */
  val logShown: Int = 12,
  /** How strong the violet is behind the line an agent just remembered (DESIGN.md: the highlight on a line of memory that changed). */
  val rememberedAlpha: Float = 0.14f,
)

/**
 * What Medra knows about the person: the notes the agents use, in their groups as the server keeps them, each with its
 * first line, when it last changed and by whom. From an agent's card ([agentId]) only the notes that agent used.
 */
@Composable
fun MemoryScreen(agentId: String?, onBack: () -> Unit, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
  val lang = ConfigurationCompat.getLocales(LocalConfiguration.current)[0]?.language
  val viewModel: MemoryViewModel = viewModel(key = "memory:${agentId.orEmpty()}") { MemoryViewModel(agentId, lang) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  MemoryList(state, onBack, onOpen, modifier)
}

@Composable
internal fun MemoryList(state: MemoryState, onBack: () -> Unit, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val scroll = rememberScrollState()
  val agent = state.listing?.agent
  Column(modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Header(onBack)
    Text(if (agent != null) stringResource(R.string.memory_of, agent.name) else stringResource(R.string.memory_title), Modifier.padding(start = 8.dp, top = 4.dp), style = MaterialTheme.typography.headlineMedium)
    Text(
      if (agent != null) stringResource(R.string.memory_hint_agent, agent.name) else stringResource(R.string.memory_hint),
      Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
      style = MaterialTheme.typography.bodyMedium,
      color = colors.onSurfaceVariant,
    )
    val listing = state.listing
    when {
      listing == null && !state.loading -> EmptyState(stringResource(R.string.memory_unreachable), icon = "cloud-off")
      listing != null && listing.empty ->
        EmptyState(stringResource(R.string.memory_empty), icon = "notebook-text", description = if (agent != null) stringResource(R.string.memory_empty_agent, agent.name) else stringResource(R.string.memory_empty_hint))
      listing != null -> listing.groups.filter { it.notes.isNotEmpty() }.forEach { GroupCard(it, onOpen) }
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

/** One group: its title above, and its notes as rows on one card. */
@Composable
private fun GroupCard(group: MemoryGroup, onOpen: (String) -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(Modifier.padding(start = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    lucide(group.icon)?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant) }
    Meta(group.title)
  }
  Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(6.dp)) {
    group.notes.forEach { NoteRowView(it, onOpen) }
  }
}

@Composable
private fun NoteRowView(note: NoteRow, onOpen: (String) -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button) { onOpen(note.name) }.padding(horizontal = 12.dp, vertical = 10.dp).testTag("note-${note.name}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      FadingText(note.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
      if (note.firstLine.isNotBlank() && note.firstLine != note.name) Text(note.firstLine, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 2)
      note.changed?.let { Meta(changedText(it)) }
    }
    lucide("chevron-right")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.outline) }
  }
}

/** "Changed by you · today 08:31", "Changed by Planner · yesterday 21:10", or only when, if nobody knows who. */
@Composable
internal fun changedText(change: NoteChange): String {
  val who = whoText(change.by, change.agent?.name)
  return if (who == null) whenText(change.at) else stringResource(R.string.memory_changed, stringResource(R.string.memory_by, who), whenText(change.at))
}

@Composable
private fun whoText(by: String?, agent: String?): String? =
  when (by) {
    "person" -> stringResource(R.string.memory_you)
    "agent" -> agent
    "outside" -> stringResource(R.string.memory_outside)
    else -> null
  }

/**
 * One note, opened from the list or from the chat's "Remembered" card at [focus], the line the agent wrote. Each line opens
 * in place to be changed or deleted; a new one is written at the end. Below, who uses the note and the log of its changes.
 */
@Composable
fun MemoryNoteScreen(name: String, focus: Int?, onBack: () -> Unit, modifier: Modifier = Modifier, settings: MemorySettings = MemorySettings()) {
  val viewModel: NoteViewModel = viewModel(key = "memory-note:$name") { NoteViewModel(name, focus) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  NotePage(
    state,
    focus = viewModel.focus,
    settings = settings,
    onBack = onBack,
    onToggle = viewModel::toggle,
    onEdit = { line, text -> viewModel.edit(line, text).await() },
    onDelete = { viewModel.delete(it).await() },
    onAdd = { viewModel.add(it).await() },
    modifier = modifier,
  )
}

@Composable
internal fun NotePage(
  state: NoteState,
  focus: Int?,
  settings: MemorySettings,
  onBack: () -> Unit,
  onToggle: (Int) -> Unit,
  onEdit: suspend (Int, String) -> Boolean,
  onDelete: suspend (Int) -> Boolean,
  onAdd: suspend (String) -> Boolean,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val scroll = rememberScrollState()
  Column(modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Header(onBack)
    val note = state.note
    if (note == null) {
      if (!state.loading) EmptyState(stringResource(R.string.memory_note_missing), icon = "notebook-text")
      return@Column
    }
    Text(note.name, Modifier.padding(start = 8.dp, top = 4.dp), style = MaterialTheme.typography.headlineMedium)
    Column(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      note.changed?.let { Meta(changedText(it)) }
      if (note.usedBy.isNotEmpty()) Meta(stringResource(R.string.memory_used_by, note.usedBy.joinToString(", ") { it.name }))
    }
    NoteLines(note, state.open, focus, settings, onToggle, onEdit, onDelete)
    problemText(state)?.let { Meta(it, Modifier.padding(start = 8.dp), color = toneColor(Tone.Danger)) }
    if (state.open == NEW_LINE) {
      Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(14.dp)) {
        LineEditor("", onSave = onAdd, onDelete = null, onClose = { onToggle(NEW_LINE) })
      }
    } else {
      MedraButton(onClick = { onToggle(NEW_LINE) }, label = stringResource(R.string.memory_line_add), icon = "plus", variant = ButtonVariant.Outline, modifier = Modifier.padding(start = 4.dp, top = 4.dp).testTag("line-add"))
    }
    if (note.log.isNotEmpty()) {
      Meta(stringResource(R.string.memory_log), Modifier.padding(start = 8.dp, top = 16.dp))
      Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        note.log.take(settings.logShown).forEach { LogRow(it) }
      }
    }
    Box(Modifier.padding(bottom = 24.dp))
  }
}

@Composable
private fun problemText(state: NoteState): String? =
  when (state.problem) {
    NoteProblem.Changed -> stringResource(R.string.memory_problem_changed)
    NoteProblem.Refused -> stringResource(R.string.memory_problem_refused, state.refused.orEmpty())
    NoteProblem.Unreachable -> stringResource(R.string.memory_problem_unreachable)
    null -> null
  }

/** The note's lines on one card, as Markdown reads: a heading leads, a list item has its bullet, an empty line is space. */
@Composable
private fun NoteLines(
  note: MemoryNote,
  open: Int?,
  focus: Int?,
  settings: MemorySettings,
  onToggle: (Int) -> Unit,
  onEdit: suspend (Int, String) -> Boolean,
  onDelete: suspend (Int) -> Boolean,
) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val t = LocalOpenMotion.current.timeline(motion)
  Column(
    Modifier.fillMaxWidth().animateContentSize(if (open != null) motion.open() else motion.close()).clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(6.dp),
  ) {
    note.lines.forEachIndexed { index, line ->
      if (line.isBlank()) {
        Box(Modifier.size(8.dp))
        return@forEachIndexed
      }
      val shape = RoundedCornerShape(14.dp)
      val marked = index == focus && open != index
      val label = stringResource(R.string.memory_line_edit, index + 1)
      Column(Modifier.fillMaxWidth()) {
        // The open line becomes its tray in place: its text is not shown twice.
        if (open != index) Box(
          Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(shape)
            .background(if (marked) colors.secondary.copy(alpha = settings.rememberedAlpha) else Color.Transparent, shape)
            .pressTone(shape, role = Role.Button) { onToggle(index) }
            .semantics { contentDescription = label }
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("line-$index"),
          contentAlignment = Alignment.CenterStart,
        ) { LineText(line) }
        AnimatedVisibility(open == index, enter = fadeIn(tween(t.contentOpen, t.contentDelay, MedraEase)), exit = fadeOut(tween(t.contentLeave, easing = MedraEase))) {
          Box(Modifier.padding(8.dp)) {
            LineEditor(line, onSave = { onEdit(index, it) }, onDelete = { onDelete(index) }, onClose = { onToggle(index) }, noteName = note.name)
          }
        }
      }
    }
  }
}

/** A line as Markdown reads it, without the marks a person does not need to see. */
@Composable
internal fun LineText(line: String) {
  val colors = MaterialTheme.colorScheme
  val heading = Regex("^\\s*(#{1,6})\\s+(.*)$").find(line)
  val bullet = Regex("^\\s*[-*+]\\s+(.*)$").find(line)
  when {
    heading != null -> Text(heading.groupValues[2], style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
    bullet != null -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Text("•", style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
      Text(bullet.groupValues[1], style = MaterialTheme.typography.bodyLarge)
    }
    else -> Text(line.trim(), style = MaterialTheme.typography.bodyLarge)
  }
}

/** The line as written, in a tray, with Save, Cancel and, for a line that exists, a delete that asks in its own square. */
@Composable
internal fun LineEditor(initial: String, onSave: suspend (String) -> Boolean, onDelete: (suspend () -> Boolean)?, onClose: () -> Unit, noteName: String = "") {
  val colors = MaterialTheme.colorScheme
  var text by remember(initial) { mutableStateOf(initial) }
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val tray by animateColorAsState(if (focused) colors.surfaceContainerHigh else colors.surfaceContainer, LocalMotion.current.press(), label = "tray")
  val focus = remember { FocusRequester() }
  LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
  val field = stringResource(R.string.memory_line_field)
  var asking by remember { mutableStateOf(false) }
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    BasicTextField(
      text,
      { text = it.replace("\n", " ") },
      Modifier.fillMaxWidth().heightIn(min = 44.dp).background(tray, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp).focusRequester(focus).testTag("line-field").semantics { contentDescription = field },
      textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
      cursorBrush = SolidColor(colors.onSurface),
      interactionSource = source,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      ActionButton(
        label = stringResource(R.string.memory_line_save),
        workingLabel = stringResource(R.string.memory_line_saving),
        doneLabel = stringResource(R.string.memory_line_saved),
        errorLabel = stringResource(R.string.memory_line_failed),
        icon = "check",
        modifier = Modifier.testTag("line-save"),
        action = { onSave(text) },
      )
      MedraButton(onClick = onClose, label = stringResource(R.string.cancel), variant = ButtonVariant.Ghost)
      if (onDelete != null) {
        Box(Modifier.weight(1f))
        ConfirmButton(
          label = stringResource(R.string.delete),
          confirmLabel = stringResource(R.string.delete),
          cancelLabel = stringResource(R.string.keep),
          onAsking = { asking = it },
          modifier = Modifier.testTag("line-delete"),
          action = onDelete,
        )
      }
    }
    // A line of memory still asks before it goes, and says what goes with it (ui/actions/Removals.kt).
    if (asking) {
      val plan = removalPlan(RemovalKind.MemoryLine)
      Text(stringResource(plan.words, noteName), style = MaterialTheme.typography.bodyMedium)
      plan.detail?.let { Meta(stringResource(it)) }
    }
  }
}

/** One change in the log: what happened to which line, by whom and when, with the line as it was struck through. */
@Composable
private fun LogRow(entry: NoteLogEntry) {
  val colors = MaterialTheme.colorScheme
  val line = (entry.line ?: 0) + 1
  val what = when {
    entry.by == "outside" -> stringResource(R.string.memory_log_outside)
    entry.op == "add" -> stringResource(R.string.memory_log_add, line)
    entry.op == "edit" -> stringResource(R.string.memory_log_edit, line)
    entry.op == "delete" -> stringResource(R.string.memory_log_delete, line)
    else -> stringResource(R.string.memory_log_made)
  }
  val who = whoText(entry.by, entry.agent?.name)
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(what, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
    entry.was?.let { Text(it, style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.LineThrough), color = colors.onSurfaceVariant) }
    entry.text?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    Meta(listOfNotNull(who?.takeIf { entry.by != "outside" }?.let { stringResource(R.string.memory_by, it) }, whenText(entry.at)).joinToString(" · "))
  }
}
