package dev.medra.app.ui.agents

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
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.selection.toggleable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.ui.home.TimeStepper
import dev.medra.app.contract.Tone
import dev.medra.app.data.Routine
import dev.medra.app.data.RouterView
import kotlinx.coroutines.launch
import dev.medra.app.ui.actions.ActionButton
import dev.medra.app.ui.actions.ActionVariant
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.ConfirmButton
import dev.medra.app.ui.actions.EditorHeader
import dev.medra.app.ui.actions.MedraButton
import androidx.compose.ui.platform.LocalContext
import dev.medra.app.settings.RemovalKind
import dev.medra.app.ui.actions.Removals
import dev.medra.app.ui.actions.removalPlan
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.AnimatedList
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.Disclosure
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

/**
 * An agent's page for what wakes it: its routines, each a card that opens in place to be changed, paused, woken now or
 * deleted, and a new one written in a card of its own at the end. The log of every wake opens from the header.
 */
@Composable
fun RoutinesScreen(
  agentId: String,
  onBack: () -> Unit,
  onLog: () -> Unit,
  modifier: Modifier = Modifier,
  /** A routine to bring into view once the list is there, such as the one a line of "Mientras no estabas" names. */
  focus: String? = null,
  /** "Ver qué pasó": a new conversation with [agent] that starts by asking about a run, its log in [say]. */
  onExplain: (agent: String, say: String) -> Unit = { _, _ -> },
  /** "Ideas de rutinas", from the header. */
  onIdeas: () -> Unit = {},
  /** A problem's fix that is a screen of Medra's (Home Assistant, what Medra learns, Avanzado). */
  onOpenInApp: (FixPlace) -> Unit = {},
) {
  val runWords = rememberRunWords()
  val app = LocalContext.current.applicationContext
  val viewModel: RoutinesViewModel = viewModel(key = "routines:$agentId") { RoutinesViewModel(agentId, recovered = dev.medra.app.data.Connection.shared().recovered, onChanged = { dev.medra.app.routines.RoutineWatch.refreshSoon(app); dev.medra.app.routines.PhonePlanRunner.refreshSoon(app) }) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val colors = MaterialTheme.colorScheme
  val scroll = rememberScrollState()
  val name = state.agent?.name ?: agentId
  Column(modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      dev.medra.app.ui.actions.TopBack(dev.medra.app.ui.actions.TopBackScreen.Routines, onBack, gap = 0.dp)
      Box(Modifier.weight(1f))
      HeaderIcon("lightbulb", stringResource(R.string.ideas_open), onIdeas)
      HeaderIcon("history", stringResource(R.string.wake_log), onLog)
    }
    Row(Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      state.agent?.let { AgentAvatar(it, LocalAvatarSettings.current.cardDp.dp) }
      Text(stringResource(R.string.routines_of, name), style = MaterialTheme.typography.headlineMedium)
    }
    Text(stringResource(R.string.routines_hint, name), Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    val routines = state.routines
    // A routine may notify while the person is away: the phone asks once for permission to post, here where it makes sense.
    dev.medra.app.ui.chat.QuestionPermission(asking = !routines.isNullOrEmpty())
    if (routines == null && !state.loading) {
      EmptyState(stringResource(R.string.routines_unreachable), icon = "cloud-off")
    }
    val context = LocalContext.current
    // Back from a setting a problem's button opened: the phone tells the server what it has now, and the cards are read again.
    var fixing by remember { mutableStateOf(false) }
    val fix = rememberFix { place -> onOpenInApp(place) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.lifecycle.compose.LifecycleResumeEffect(fixing) {
      if (fixing) {
        fixing = false
        scope.launch { dev.medra.app.routines.RoutineWatch.refresh(context); viewModel.load() }
      }
      onPauseOrDispose {}
    }
    val focused = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val focusShown = routines?.any { it.id == focus } == true
    val openMillis = LocalMotion.current.openMillis.toLong()
    // The cards come in with the opening motion, so it is brought into view once they have landed.
    androidx.compose.runtime.LaunchedEffect(focusShown) { if (focusShown) { kotlinx.coroutines.delay(openMillis); runCatching { focused.bringIntoView() } } }
    AnimatedList(routines.orEmpty().filter { it.id !in state.hidden }, key = { it.id }, spacing = 8.dp) { routine ->
      Box(if (routine.id == focus) Modifier.bringIntoViewRequester(focused) else Modifier) {
      RoutineCard(
        routine,
        open = state.open == routine.id,
        refused = state.refused.takeIf { state.open == routine.id },
        advanced = state.advanced,
        onToggle = { viewModel.toggle(routine.id) },
        onSave = { viewModel.save(routine.id, it).await() },
        onPause = { viewModel.setPaused(routine.id, !routine.paused).await() },
        onWake = { viewModel.wake(routine.id).await() },
        plan = PlanActions(
          onValue = { row, value, new -> viewModel.setValue(routine.id, row, value, new).await() },
          onHour = { viewModel.setHour(routine.id, it).await() },
          onTry = { viewModel.tryNow(routine.id).await() != null },
          onActivate = { viewModel.activate(routine.id).await() },
          onDecline = { viewModel.decline(routine.id) },
          onExplain = { run -> onExplain(routine.agent, runQuestion(routine.name, run, runWords)) },
          onRuns = { viewModel.loadRuns(routine.id) },
          onEntities = { viewModel.loadEntities() },
          onTryLast = { viewModel.tryLast(routine.id).await() },
          onNotes = { viewModel.setNotes(routine.id, it).await() },
          onTakeTemplate = { viewModel.takeTemplate(routine.id).await() },
          onFix = { place -> fixing = true; fix(place) },
        ),
        runs = state.runs[routine.id],
        entities = state.entities,
        agentName = name,
        // It leaves the list at once with Undo, and is deleted once the Undo is over (ui/actions/Removals.kt).
        onDelete = {
          val plan = removalPlan(RemovalKind.Routine)
          Removals.shared.remove(
            RemovalKind.Routine,
            context.getString(plan.words, routine.name),
            plan.detail?.let(context::getString),
            hide = { viewModel.hide(routine.id, true) },
            restore = { viewModel.hide(routine.id, false) },
            commit = { viewModel.deleteForGood(routine.id) },
          )
        },
      )
      }
    }
    if (routines != null) {
      if (state.open == NEW_ROUTINE) {
        CardShell(open = true) {
          RoutineEditor(RoutineDraft(), refused = state.refused, onSave = { viewModel.save(null, it).await() }, onClose = { viewModel.toggle(NEW_ROUTINE) }, advanced = state.advanced)
        }
      } else {
        MedraButton(onClick = { viewModel.toggle(NEW_ROUTINE) }, label = stringResource(R.string.routine_add), icon = "plus", variant = ButtonVariant.Tonal, modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 24.dp))
      }
    }
    val features by dev.medra.app.features.Features.states.collectAsState()
    state.router?.takeIf { !it.isEmpty && dev.medra.app.features.pieceOn(dev.medra.app.features.PhonePiece.RouterView, features) }?.let { known ->
      RouterSection(name, known, onForgetExample = { viewModel.forget(example = it).await() }, onForgetKeyword = { viewModel.forget(word = it).await() })
    }
  }
}

/**
 * What reaches the agent from the phone's notifications, as the router knows it besides the agent's description: the
 * examples and keywords the person's corrections left, each deleted with its own button, and the ones set in the server's
 * settings, listed only.
 */
@Composable
private fun RouterSection(name: String, known: RouterView, onForgetExample: suspend (String) -> Boolean, onForgetKeyword: suspend (String) -> Boolean) {
  val colors = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(stringResource(R.string.router_section, name), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.router_section_hint), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    known.examples.forEach { e ->
      val line = stringResource(if (e.positive) R.string.router_for else R.string.router_not_for, e.text)
      ForgetRow(line, stringResource(R.string.router_forget, e.text)) { onForgetExample(e.id) }
    }
    known.keywords.forEach { k ->
      ForgetRow(stringResource(R.string.router_keyword, k.word, (k.weight * 100).toInt()), stringResource(R.string.router_forget, k.word)) { onForgetKeyword(k.word) }
    }
    val set = known.set.keywords + known.set.examples
    if (set.isNotEmpty()) Meta(stringResource(R.string.router_set, set.joinToString(", ")))
  }
}

@Composable
private fun ForgetRow(line: String, forget: String, onForget: suspend () -> Boolean) {
  val scope = androidx.compose.runtime.rememberCoroutineScope()
  var busy by remember { mutableStateOf(false) }
  Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(line, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
    MedraButton(
      onClick = { busy = true; scope.launch { onForget(); busy = false } },
      icon = "x",
      description = forget,
      variant = ButtonVariant.Ghost,
      size = dev.medra.app.ui.actions.ButtonSize.Icon,
      enabled = !busy,
    )
  }
}

@Composable
private fun HeaderIcon(icon: String, description: String, onClick: () -> Unit) {
  Box(Modifier.size(48.dp).pressTone(RoundedCornerShape(24.dp), onClick = onClick).semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
    lucide(icon)?.let { Icon(it, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurface) }
  }
}

@Composable
private fun CardShell(open: Boolean, content: @Composable () -> Unit) {
  val motion = LocalMotion.current
  Column(
    Modifier.fillMaxWidth().animateContentSize(if (open) motion.open() else motion.close()).clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) { content() }
}

/**
 * One routine: its name, when it wakes, what wakes it besides, when it wakes next and how its last wake went. A tap opens
 * its editor inside the card; the editor arrives after the card grows and leaves before it folds back.
 */
@Composable
private fun RoutineCard(
  routine: Routine,
  open: Boolean,
  refused: String?,
  onToggle: () -> Unit,
  onSave: suspend (RoutineDraft) -> Boolean,
  onPause: suspend () -> Boolean,
  onWake: suspend () -> Boolean,
  onDelete: () -> Unit,
  advanced: Set<String> = emptySet(),
  plan: PlanActions? = null,
  runs: List<dev.medra.app.data.StepRun>? = null,
  entities: List<dev.medra.app.data.HomeEntity>? = null,
  agentName: String = "",
) {
  val t = LocalOpenMotion.current.timeline(LocalMotion.current)
  CardShell(open) {
    if (routine.plan != null && plan != null) {
      // A routine of steps is its plan card; the header below opens its editor, pause and delete as any routine's.
      Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onToggle).padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FadingText(routine.name, Modifier.weight(1f), MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
          if (routine.paused && !routine.proposed) Meta(stringResource(R.string.routine_paused))
          lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, stringResource(R.string.routine_edit), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        routine.schedule?.takeIf { it.kind != "day" && it.kind != "weekdays" }?.let { Text(scheduleText(it), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium) }
        if (routine.events.isNotEmpty()) Text(stringResource(R.string.routine_on_event, eventsText(routine.events)), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium)
      }
      PlanSection(routine, open, runs, entities, agentName, plan)
      AnimatedVisibility(open && !routine.proposed, enter = fadeIn(tween(t.contentOpen, t.contentDelay, MedraEase)), exit = fadeOut(tween(t.contentLeave, easing = MedraEase))) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          RoutineEditor(RoutineDraft.of(routine), refused = refused, onSave = onSave, onClose = onToggle, advanced = advanced, startAdvanced = routine.advanced)
          FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // A routine that is off is turned on by the card's Activar, which knows what still keeps it off.
            if (showsPause(routine)) {
              ActionButton(
                label = stringResource(R.string.pause),
                doneLabel = stringResource(R.string.routine_paused),
                errorLabel = stringResource(R.string.routine_save_failed),
                icon = "pause",
                variant = ActionVariant.Ghost,
                action = onPause,
              )
            }
            MedraButton(onClick = onDelete, label = stringResource(R.string.delete), icon = "trash-2", variant = ButtonVariant.Ghost)
          }
        }
      }
      return@CardShell
    }
    Column(
      Modifier.fillMaxWidth().alpha(if (routine.paused) 0.55f else 1f).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onToggle).padding(horizontal = 4.dp, vertical = 2.dp),
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FadingText(routine.name, Modifier.weight(1f), MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
        if (routine.paused) Meta(stringResource(R.string.routine_paused))
        lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, stringResource(R.string.routine_edit), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
      }
      routine.schedule?.let { Text(scheduleText(it), style = MaterialTheme.typography.bodyMedium) }
      if (routine.events.isNotEmpty()) Text(stringResource(R.string.routine_on_event, eventsText(routine.events)), style = MaterialTheme.typography.bodyMedium)
      routine.next?.let { Meta(stringResource(R.string.routine_next, whenText(it))) }
      routine.last?.let { last -> Meta(stringResource(R.string.routine_last, whenText(last.at) + " · " + outcomeText(last)), color = if (last.waiting) toneColor(Tone.Warn) else MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    // Its status, what keeps it off and what is only said, the same as on a card of steps.
    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { RoutineNotices(routine, cardOf(routine), plan?.onFix ?: {}) }
    AnimatedVisibility(open, enter = fadeIn(tween(t.contentOpen, t.contentDelay, MedraEase)), exit = fadeOut(tween(t.contentLeave, easing = MedraEase))) {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RoutineEditor(RoutineDraft.of(routine), refused = refused, onSave = onSave, onClose = onToggle, advanced = advanced, startAdvanced = routine.advanced)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          ActionButton(
            label = stringResource(R.string.routine_wake_now),
            workingLabel = stringResource(R.string.routine_waking),
            doneLabel = stringResource(R.string.routine_woken),
            errorLabel = stringResource(R.string.routine_wake_failed),
            icon = "alarm-clock",
            variant = ActionVariant.Ghost,
            action = onWake,
          )
          ActionButton(
            label = stringResource(if (routine.paused) R.string.resume else R.string.pause),
            doneLabel = stringResource(if (routine.paused) R.string.resume_done else R.string.routine_paused),
            errorLabel = stringResource(R.string.routine_save_failed),
            icon = if (routine.paused) "play" else "pause",
            variant = ActionVariant.Ghost,
            action = onPause,
          )
          MedraButton(onClick = onDelete, label = stringResource(R.string.delete), icon = "trash-2", variant = ButtonVariant.Ghost)
        }
      }
    }
  }
}

/**
 * The fields of a routine, in the order a person thinks of it: its name, what it does, when, and what else wakes it.
 * Save checks the draft first and says next to it what is missing; the server's own refusal shows below.
 */
@Composable
internal fun RoutineEditor(
  initial: RoutineDraft,
  refused: String?,
  onSave: suspend (RoutineDraft) -> Boolean,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
  /** The kinds of schedule the server calls advanced: they are under Avanzado, not choices under "Cuándo". */
  advanced: Set<String> = emptySet(),
  /** The routine uses an advanced kind already, as its row says: Avanzado starts open. */
  startAdvanced: Boolean = false,
) {
  val choices = whenChoices(advanced)
  val extra = advancedChoices(advanced)
  var draft by remember(initial) { mutableStateOf(initial) }
  var tried by remember { mutableStateOf(false) }
  val problems = if (tried) draft.problems() else emptyList()
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    // Its header: the cross leaves the routine as it was, the check keeps it once the draft is complete (docs/DESIGN.md).
    EditorHeader(
      changed = draft != initial,
      onSave = {
        tried = true
        draft.problems().isEmpty() && onSave(draft)
      },
      onClose = onClose,
      tag = "routine",
    )
    TrayField(stringResource(R.string.routine_name), draft.name, "routine-name") { draft = draft.copy(name = it) }
    TrayField(stringResource(R.string.routine_prompt), draft.prompt, "routine-prompt", lines = 3) { draft = draft.copy(prompt = it) }
    // An advanced kind is not a choice here: a routine that uses one shows no choice taken, a line that says so, and its
    // fields in Avanzado. Which kinds are advanced is the server's word, not the phone's.
    ToneChoice(stringResource(R.string.routine_when), choices.map { whenLabel(it) to (it == draft.whenKind) }) { i -> draft = draft.copy(whenKind = choices[i]) }
    if (draft.whenKind in extra) Meta(stringResource(R.string.routine_when_cron_in_use)) else WhenFields(draft, initial, choices) { draft = it }
    Meta(stringResource(R.string.routine_events))
    WakeEvent.entries.forEach { event ->
      val on = event in draft.events
      EventSwitch(eventName(event), on) { draft = draft.copy(events = if (it) draft.events + (event to "") else draft.events - event) }
      if (on) TrayField(matchLabel(event), draft.events[event].orEmpty(), "routine-match-${event.key}") { draft = draft.copy(events = draft.events + (event to it)) }
    }
    // Avanzado: the advanced kinds, folded away unless the routine already uses one. Cron is written, and writing it
    // chooses it; any other advanced kind is a choice of its own there, with its fields.
    if (extra.isNotEmpty()) {
      var open by remember(initial) { mutableStateOf(startAdvanced || initial.whenKind in extra) }
      AdvancedToggle(open) { open = !open }
      Disclosure(open) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          val others = extra.filter { it != WhenKind.Cron }
          if (others.isNotEmpty()) {
            ToneChoice(stringResource(R.string.routine_when), others.map { whenLabel(it) to (it == draft.whenKind) }) { i -> draft = draft.copy(whenKind = others[i]) }
            if (draft.whenKind in others) WhenFields(draft, initial, choices) { draft = it }
          }
          if (WhenKind.Cron in extra) {
            TrayField(stringResource(R.string.routine_cron), draft.cron, "routine-cron") { draft = draft.withCron(it, choices) }
            Meta(stringResource(R.string.routine_cron_hint))
          }
        }
      }
    }
    problems.forEach { Meta(problemText(it), color = toneColor(Tone.Danger)) }
    refused?.let { Meta(stringResource(R.string.routine_refused, it), color = toneColor(Tone.Danger)) }
  }
}

/** The fields of the schedule [draft] has, whichever place shows them: a time, every few hours, or a cron expression. */
@Composable
private fun WhenFields(draft: RoutineDraft, initial: RoutineDraft, choices: List<WhenKind>, onChange: (RoutineDraft) -> Unit) {
  when (draft.whenKind) {
    WhenKind.Day, WhenKind.Weekdays -> TimeStepper(stringResource(R.string.routine_at), draft.at, "routine-at") { onChange(draft.copy(at = it)) }
    WhenKind.Hours -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      // The text is kept as typed, so clearing the field leaves it empty rather than a 0 to type after.
      var every by remember(initial) { mutableStateOf(draft.every.toString()) }
      TrayField(stringResource(R.string.routine_every), every, "routine-every", number = true) { every = it; onChange(draft.copy(every = it.trim().toIntOrNull() ?: 0)) }
      TimeStepper(stringResource(R.string.routine_from), draft.start, "routine-start") { onChange(draft.copy(start = it)) }
      TimeStepper(stringResource(R.string.routine_to), draft.end, "routine-end") { onChange(draft.copy(end = it)) }
    }
    // Cron as a plain choice, when the server does not call it advanced.
    WhenKind.Cron -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      TrayField(stringResource(R.string.routine_cron), draft.cron, "routine-cron") { onChange(draft.copy(cron = it)) }
      Meta(stringResource(R.string.routine_cron_hint))
    }
    WhenKind.None -> Unit
  }
}

/** The row that opens and folds the editor's Avanzado in place, with a chevron that says which way it goes. */
@Composable
private fun AdvancedToggle(open: Boolean, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).pressTone(RoundedCornerShape(14.dp), role = Role.Button, onClick = onClick).padding(horizontal = 4.dp).testTag("routine-advanced"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(stringResource(R.string.routine_advanced), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
  }
}

@Composable
private fun whenLabel(kind: WhenKind): String =
  when (kind) {
    WhenKind.None -> stringResource(R.string.routine_when_none)
    WhenKind.Day -> stringResource(R.string.routine_when_day)
    WhenKind.Weekdays -> stringResource(R.string.routine_when_weekdays)
    WhenKind.Hours -> stringResource(R.string.routine_when_hours)
    WhenKind.Cron -> stringResource(R.string.routine_when_cron)
  }

@Composable
private fun problemText(problem: DraftProblem): String =
  when (problem) {
    DraftProblem.NoName -> stringResource(R.string.routine_problem_name)
    DraftProblem.NoPrompt -> stringResource(R.string.routine_problem_prompt)
    DraftProblem.NothingWakes -> stringResource(R.string.routine_problem_nothing)
    DraftProblem.BadTime -> stringResource(R.string.routine_problem_time)
    DraftProblem.BadEvery -> stringResource(R.string.routine_problem_every)
    DraftProblem.BadCron -> stringResource(R.string.routine_problem_cron)
  }

/** A field as a tray: a tone off the card and no line at rest, a deeper tone while it is being typed in. */
@Composable
private fun TrayField(label: String, value: String, tag: String, modifier: Modifier = Modifier, lines: Int = 1, number: Boolean = false, onChange: (String) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val tray by animateColorAsState(if (focused) colors.surfaceContainerHigh else colors.surfaceContainer, LocalMotion.current.press(), label = "tray")
  Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Meta(label)
    BasicTextField(
      value,
      onChange,
      Modifier.fillMaxWidth().heightIn(min = 44.dp).background(tray, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp).testTag(tag).semantics { contentDescription = label },
      textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
      cursorBrush = SolidColor(colors.onSurface),
      singleLine = lines == 1,
      minLines = lines,
      keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
      interactionSource = source,
    )
  }
}

/**
 * A switch for one event. The card it sits on has the tone the form's switch uses for its track, so here the track takes
 * the tone of the fields, a step off the card, and when on the fill tone.
 */
@Composable
private fun EventSwitch(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val track by animateColorAsState(if (on) colors.primary else colors.surfaceContainerHigh, motion.press(), label = "track")
  val knob by animateColorAsState(if (on) colors.onPrimary else colors.onSurfaceVariant, motion.press(), label = "knob")
  val x by animateDpAsState(if (on) 24.dp else 4.dp, motion.close(), label = "knob x")
  Row(
    Modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(on, role = Role.Switch, interactionSource = null, indication = null, onValueChange = onChange),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Box(Modifier.size(52.dp, 32.dp).background(track, RoundedCornerShape(16.dp))) {
      Box(Modifier.offset(x = x, y = 4.dp).size(24.dp).background(knob, RoundedCornerShape(12.dp)))
    }
  }
}
