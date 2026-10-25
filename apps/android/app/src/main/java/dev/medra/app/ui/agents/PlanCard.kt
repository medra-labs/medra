package dev.medra.app.ui.agents

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.HomeEntity
import dev.medra.app.data.PlanRow
import dev.medra.app.data.PlanValue
import dev.medra.app.data.Routine
import dev.medra.app.data.StepRecord
import dev.medra.app.data.StepRun
import dev.medra.app.data.TryLast
import dev.medra.app.ui.actions.ActionButton
import dev.medra.app.ui.actions.ActionVariant
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.home.TimeStepper
import dev.medra.app.ui.motion.Disclosure
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.toneColor
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate

/** What the plan card can do: each a call to the server that says whether it worked, read back where it changes something. */
class PlanActions(
  val onValue: suspend (PlanRow, PlanValue, JsonElement) -> Boolean,
  val onHour: suspend (String) -> Boolean,
  val onTry: suspend () -> Boolean,
  val onActivate: suspend () -> Boolean,
  val onDecline: () -> Unit,
  val onExplain: (StepRun) -> Unit,
  val onRuns: () -> Unit,
  val onEntities: () -> Unit,
  /** "Probar con lo último": what would have happened; null when it could not be asked. */
  val onTryLast: suspend () -> TryLast? = { null },
  /** The notes of a thinking agent's routine, changed or cleared (""), read back. */
  val onNotes: suspend (String) -> Boolean = { false },
  /** Takes the newer version of the template it was made from. */
  val onTakeTemplate: suspend () -> Boolean = { false },
  /** A problem's button: to Android's setting or to Medra's own screen. */
  val onFix: (FixPlace) -> Unit = {},
)

/**
 * A routine of fixed steps as its card, in four parts (docs/PLATFORM.md, "Routines for many people", "The shape"):
 * "Cuándo", "Solo si", "Pasos" (fixed steps grey and the model's in the agent's violet, each with its own "solo si") and
 * "Al terminar", all in the server's words; then what it will change and read, its status lines, why it cannot be
 * activated yet with the way to fix each thing, what is only said, its notes, a newer version of its template, and its
 * buttons, chosen by [cardOf]. Open, the timeline of its runs. A value is changed in place: tapped, it unfolds its stepper
 * or picker inside the row.
 */
@Composable
internal fun PlanSection(routine: Routine, open: Boolean, runs: List<StepRun>?, entities: List<HomeEntity>?, agentName: String, actions: PlanActions) {
  val plan = routine.plan ?: return
  val view = cardOf(routine)
  var editing by remember(routine.id) { mutableStateOf<String?>(null) }
  var tried by remember(routine.id) { mutableStateOf<TryLast?>(null) }
  val would = wouldOf(tried)
  Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val at = routine.schedule?.takeIf { it.kind == "day" || it.kind == "weekdays" }?.at
    if (view.whenLines.isNotEmpty() || at != null) {
      PartRow(stringResource(R.string.card_when)) {
        view.whenLines.forEachIndexed { i, line ->
          if (i == view.hourLine && at != null) ValueChip(line, editing == "hour") { editing = if (editing == "hour") null else "hour" }
          else Text(line, style = MaterialTheme.typography.bodyMedium)
        }
        // A server that does not word its triggers yet: the hour alone, still changed in place.
        if (view.whenLines.isEmpty() && at != null) ValueChip(stringResource(R.string.plan_at, at), editing == "hour") { editing = if (editing == "hour") null else "hour" }
      }
      if (at != null) Disclosure(editing == "hour") { HourEditor(at) { new -> actions.onHour(new).also { if (it) editing = null } } }
    }
    view.onlyIf?.let { guard ->
      PartRow(stringResource(R.string.card_only_if)) {
        if (guard.lines.size > 1) Meta(guard.said)
        guard.lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
      }
    }
    PartRow(stringResource(R.string.card_steps)) {
      plan.rows.forEach { row ->
        PlanRowView(row, editing, entities, { editing = if (editing == it) null else it }, actions, would[row.index].takeIf { row.phase == "steps" }) { editing = null }
      }
    }
    view.restore?.let { PartRow(stringResource(R.string.card_after)) { Text(it, style = MaterialTheme.typography.bodyMedium) } }
    val touched = listOfNotNull(
      plan.changes.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.plan_changes, it.joinToString(", ")) },
      plan.reads.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.plan_reads, it.joinToString(", ")) },
    )
    if (touched.isNotEmpty()) Meta(touched.joinToString("     "))
    RoutineNotices(routine, view, actions.onFix)
    if (routine.proposed) Meta(stringResource(R.string.plan_proposed, agentName))
    view.notes?.let { NotesEditor(it, actions.onNotes) }
    view.newer?.let { version ->
      Meta(stringResource(R.string.card_newer, version))
      ActionButton(
        label = stringResource(R.string.card_take_newer),
        workingLabel = stringResource(R.string.card_taking_newer),
        doneLabel = stringResource(R.string.card_took_newer),
        errorLabel = stringResource(R.string.card_take_newer_failed),
        icon = "refresh-cw",
        variant = ActionVariant.Ghost,
        action = actions.onTakeTemplate,
      )
    }
    if (!routine.paused) runLine(routine.lastRun, LocalDate.now())?.let { line -> RunLineText(line, routine.lastRun?.at) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      view.buttons.forEach { button ->
        when (button) {
          CardButton.Activate -> {
            ActionButton(
              label = stringResource(R.string.plan_activate),
              workingLabel = stringResource(R.string.plan_activating),
              doneLabel = stringResource(R.string.plan_activated),
              errorLabel = stringResource(R.string.plan_activate_failed),
              icon = "power",
              enabled = view.canActivate(),
              action = actions.onActivate,
            )
            if (routine.proposed) MedraButton(onClick = actions.onDecline, label = stringResource(R.string.plan_not_now), variant = ButtonVariant.Ghost)
          }
          CardButton.TryNow -> ActionButton(
            label = stringResource(R.string.plan_try),
            workingLabel = stringResource(R.string.plan_trying),
            doneLabel = stringResource(R.string.plan_tried),
            errorLabel = stringResource(R.string.plan_try_failed),
            icon = "play",
            variant = ActionVariant.Ghost,
            action = actions.onTry,
          )
          CardButton.TryLast -> ActionButton(
            label = stringResource(R.string.card_try_last),
            workingLabel = stringResource(R.string.card_trying_last),
            doneLabel = stringResource(R.string.card_tried_last),
            errorLabel = stringResource(R.string.card_try_last_failed),
            icon = "history",
            variant = ActionVariant.Ghost,
            action = { actions.onTryLast()?.also { tried = it } != null },
          )
          CardButton.TakeTemplate -> Unit
        }
      }
    }
    if (CardButton.Activate in view.buttons && !view.canActivate()) Meta(stringResource(R.string.card_blocked))
    // What "Probar con lo último" found, said once; each step's own answer is on its row above.
    Disclosure(tried != null) { tried?.let { Text(it.said, Modifier.testTag("card-try-last"), style = MaterialTheme.typography.bodyMedium) } }
    if (open) {
      LaunchedEffect(routine.id) { actions.onRuns() }
      Timeline(runs, actions.onExplain)
    }
  }
  LaunchedEffect(editing) { if (editing?.startsWith("entity") == true) actions.onEntities() }
}

@Composable
private fun RunLineText(line: RunLine, at: String?) {
  val day = whenText(at).replaceFirstChar { it.uppercase() }
  val text = when (line.outcome) {
    RunOutcome.Ok -> stringResource(R.string.plan_run_ok, day)
    RunOutcome.Running -> stringResource(R.string.plan_run_running, day)
    RunOutcome.Failed -> line.failed?.let { stringResource(R.string.plan_run_failed, day, it) } ?: stringResource(R.string.plan_run_failed_plain, day)
  }
  Meta(text, color = if (line.outcome == RunOutcome.Failed) toneColor(Tone.Danger) else MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * One step as a row of "Pasos": a dot and its line, in grey for a fixed step and violet for the model's, what kind it is
 * when it is not a plain action, its own "solo si", its values, and what it would have done with the last real start.
 */
@Composable
private fun PlanRowView(row: PlanRow, editing: String?, entities: List<HomeEntity>?, onEdit: (String) -> Unit, actions: PlanActions, would: String?, onSaved: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val tint = if (row.byModel) colors.secondary else colors.onSurfaceVariant
  val kind = when {
    row.kind == "model" -> R.string.plan_kind_model
    row.phase == "fallback" -> R.string.plan_kind_fallback
    row.kind == "check" -> R.string.plan_kind_check
    row.kind == "wait" -> R.string.plan_kind_wait
    else -> null
  }
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Box(Modifier.padding(top = 7.dp).size(6.dp).background(tint, CircleShape))
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        kind?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = tint) }
        if (row.kind != "wait") {
          Text(row.describe, style = MaterialTheme.typography.bodyMedium, color = if (row.byModel) colors.secondary else colors.onSurface)
        }
        row.onlyIf?.let { guard -> Meta(stringResource(R.string.card_step_only_if, guard.lines.joinToString(" · "))) }
        row.expect?.let { e ->
          val field = e.pointer.orEmpty().substringAfterLast('/')
          val op = checkSymbol(e.op)
          Meta(stringResource(R.string.plan_check, field, op, textOf(e.value).ifEmpty { e.value.toString() }))
        }
        if (row.values.isNotEmpty()) {
          FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            row.values.forEach { v ->
              val key = valueKey(row, v)
              ValueChip(valueText(v, entities), editing == key) { onEdit(key) }
            }
          }
        }
        would?.let { Meta(wouldWord(it), color = if (it == "run") colors.onSurface else colors.onSurfaceVariant) }
      }
    }
    row.values.forEach { v ->
      val key = valueKey(row, v)
      Disclosure(editing == key) {
        ValueEditor(v, entities) { new -> actions.onValue(row, v, new).also { if (it) onSaved() } }
      }
    }
  }
}

private fun valueKey(row: PlanRow, v: PlanValue): String = (if (v.unit == "entity") "entity:" else "value:") + row.phase + ":" + row.index + ":" + v.path.joinToString("/")

@Composable
private fun valueText(v: PlanValue, entities: List<HomeEntity>?): String {
  if (v.unit == "entity") {
    val id = textOf(v.value)
    return entities?.firstOrNull { it.id == id }?.name ?: id
  }
  val a = amountOf(v.unit, v.value)
  val shown = when (a.unit) {
    AmountUnit.Minutes -> stringResource(R.string.plan_minutes, a.number)
    AmountUnit.Seconds -> stringResource(R.string.plan_seconds, a.number)
    AmountUnit.Plain -> a.number
  }
  return if (v.unit == "minutes") stringResource(R.string.plan_offset, a.number) else if (v.label != null && v.unit == "number") "${v.label}: $shown" else shown
}

/** A value that can be changed in place: a tray with its value, a deeper tone while its editor is open. */
@Composable
internal fun ValueChip(text: String, open: Boolean, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val tone by animateColorAsState(if (open) colors.surfaceContainerHigh else colors.surfaceContainer, LocalMotion.current.press(), label = "value")
  val change = stringResource(R.string.plan_change, text)
  Row(
    Modifier.clip(RoundedCornerShape(12.dp)).background(tone).pressTone(RoundedCornerShape(12.dp), role = Role.Button, onClick = onClick).semantics { contentDescription = change }.padding(horizontal = 10.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(text, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
  }
}

@Composable
private fun HourEditor(at: String, onSave: suspend (String) -> Boolean) {
  var draft by remember(at) { mutableStateOf(at) }
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    TimeStepper(stringResource(R.string.routine_at), draft, "plan-hour") { draft = it }
    SaveButton(enabled = draft != at) { onSave(draft) }
  }
}

/** The editor of one value: a stepper for a number, minutes or seconds; for a device, its name from the list or typed. */
@Composable
private fun ValueEditor(v: PlanValue, entities: List<HomeEntity>?, onSave: suspend (JsonElement) -> Boolean) {
  Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (v.unit == "entity") {
      var draft by remember(v.value) { mutableStateOf(textOf(v.value)) }
      entities?.takeIf { it.isNotEmpty() }?.let { list ->
        Meta(stringResource(R.string.plan_entity))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          list.forEach { e -> ValueChip(e.name, e.id == draft) { draft = e.id } }
        }
      }
      EntityField(draft) { draft = it }
      SaveButton(enabled = draft.isNotBlank() && draft != textOf(v.value)) { onSave(JsonPrimitive(draft.trim())) }
    } else {
      val start = numberOf(v.value) ?: 0.0
      var now by remember(v.value) { mutableStateOf(start) }
      Row(verticalAlignment = Alignment.CenterVertically) {
        StepButton("minus", stringResource(R.string.plan_less)) { now = numberOf(stepped(v.unit, now, -1)) ?: now }
        Text(valueText(v.copy(value = JsonPrimitive(now)), null), Modifier.widthIn(min = 72.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        StepButton("plus", stringResource(R.string.plan_more)) { now = numberOf(stepped(v.unit, now, 1)) ?: now }
      }
      SaveButton(enabled = now != start) { onSave(stepped(v.unit, now, 0)) }
    }
  }
}

@Composable
internal fun StepButton(icon: String, label: String, onClick: () -> Unit) {
  Box(Modifier.size(44.dp).semantics { contentDescription = label }.pressTone(CircleShape, onClick = onClick), contentAlignment = Alignment.Center) {
    lucide(icon)?.let { Icon(it, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}

@Composable
private fun SaveButton(enabled: Boolean, onSave: suspend () -> Boolean) {
  ActionButton(
    label = stringResource(R.string.plan_save),
    workingLabel = stringResource(R.string.plan_saving),
    doneLabel = stringResource(R.string.plan_saved),
    errorLabel = stringResource(R.string.plan_save_failed),
    icon = "check",
    variant = ActionVariant.Ghost,
    enabled = enabled,
    action = onSave,
  )
}

@Composable
private fun EntityField(value: String, onChange: (String) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val tray by animateColorAsState(if (focused) colors.surfaceContainerHigh else colors.surfaceContainer, LocalMotion.current.press(), label = "tray")
  val label = stringResource(R.string.plan_entity_type)
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Meta(label)
    BasicTextField(
      value,
      onChange,
      Modifier.fillMaxWidth().heightIn(min = 44.dp).background(tray, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp).testTag("plan-entity").semantics { contentDescription = label },
      textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
      cursorBrush = SolidColor(colors.onSurface),
      singleLine = true,
      interactionSource = source,
    )
  }
}

/** The runs of the routine, newest first: one line per step with how it ended, its tries and reads, and why it failed. */
@Composable
private fun Timeline(runs: List<StepRun>?, onExplain: (StepRun) -> Unit) {
  Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(stringResource(R.string.plan_runs), style = MaterialTheme.typography.titleSmall)
    if (runs != null && runs.isEmpty()) Meta(stringResource(R.string.plan_runs_empty))
    runs.orEmpty().forEach { run ->
      Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        val failed = run.state == "failed" || run.state == "interrupted"
        val head = whenText(run.started).replaceFirstChar { it.uppercase() }
        Text(
          if (failed) stringResource(R.string.plan_run_failed_plain, head) else if (run.state == "running") stringResource(R.string.plan_run_running, head) else stringResource(R.string.plan_run_ok, head),
          style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
          color = if (failed) toneColor(Tone.Danger) else MaterialTheme.colorScheme.onSurface,
        )
        run.steps.forEach { StepLine(it) }
        MedraButton(onClick = { onExplain(run) }, label = stringResource(R.string.plan_explain), icon = "message-circle", variant = ButtonVariant.Ghost)
      }
    }
  }
}

@Composable
private fun StepLine(step: StepRecord) {
  val outcome = stepOutcome(step)
  val color: Color = when (outcome) {
    StepOutcome.Ok -> toneColor(Tone.Ok)
    StepOutcome.Failed -> toneColor(Tone.Danger)
    else -> MaterialTheme.colorScheme.onSurfaceVariant
  }
  val parts = buildList {
    add(outcomeWord(outcome))
    if (step.tries > 1) add(stringResource(R.string.plan_tries, step.tries))
    if (step.polls > 0) add(stringResource(R.string.plan_polls, step.polls))
  }
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Box(Modifier.padding(top = 7.dp).size(6.dp).background(color, CircleShape))
    Column(Modifier.weight(1f)) {
      Text(stringResource(R.string.plan_step_line, step.line, parts.joinToString(" · ")), style = MaterialTheme.typography.bodySmall)
      step.error?.let { Meta(it, color = toneColor(Tone.Danger)) }
    }
  }
}

@Composable
internal fun outcomeWord(outcome: StepOutcome): String =
  stringResource(
    when (outcome) {
      StepOutcome.Ok -> R.string.plan_step_ok
      StepOutcome.Failed -> R.string.plan_step_failed
      StepOutcome.Skipped -> R.string.plan_step_skipped
      StepOutcome.Running -> R.string.plan_step_running
    },
  )

/** The words "Ver qué pasó" sends, from the screen's strings. */
@Composable
internal fun rememberRunWords(): RunWords {
  val context = LocalContext.current
  return remember(context) {
    object : RunWords {
      override fun step(record: StepRecord, outcome: StepOutcome): String {
        val word = context.getString(
          when (outcome) {
            StepOutcome.Ok -> R.string.plan_step_ok
            StepOutcome.Failed -> R.string.plan_step_failed
            StepOutcome.Skipped -> R.string.plan_step_skipped
            StepOutcome.Running -> R.string.plan_step_running
          },
        )
        return "- " + context.getString(R.string.plan_explain_step, record.line, word, record.tries, record.error?.let { " ($it)" }.orEmpty())
      }

      override fun ask(name: String, steps: List<String>): String = context.getString(R.string.plan_explain_ask, name, steps.joinToString("\n"))
    }
  }
}

/** Every operator a check step can have (`op` in services' steps.py), as a symbol that reads the same in any language. */
val CHECK_SYMBOLS: Map<String, String> = mapOf("eq" to "=", "in" to "∈", "has" to "∋", "gte" to "≥", "lte" to "≤")

fun checkSymbol(op: String?): String = CHECK_SYMBOLS[op] ?: op.orEmpty()
