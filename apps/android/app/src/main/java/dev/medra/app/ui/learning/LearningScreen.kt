package dev.medra.app.ui.learning

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.Fact
import dev.medra.app.data.LearnerRow
import dev.medra.app.data.LearningApi
import dev.medra.app.data.SignalOff
import dev.medra.app.learning.Permissions
import dev.medra.app.learning.PhonePermission
import dev.medra.app.learning.SignalKind
import dev.medra.app.settings.RemovalKind
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.EditorHeader
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.MedraSwitch
import dev.medra.app.ui.actions.Removals
import dev.medra.app.ui.actions.removalPlan
import dev.medra.app.ui.agents.whenText
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.ElasticEase
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.EmptyState
import dev.medra.app.ui.render.toneColor

/**
 * "Lo que sé de ti", the one place for what Medra knows (docs/plans/phase-1-memory.md, batch 3): the sections of
 * `GET /memory/about` ([KnownSections]): facts by kind, places, preferences, note lines and proposals, each with its origin
 * and the actions it offers. A server without that view shows the facts of `GET /learning` as before: by kind, each with
 * where it came from, how sure and when it was last seen; Corregir opens it in place with the shared save, Olvidar takes it
 * away with Undo, and a kind can be forgotten whole. Under them, a switch for each signal and each learner, the adviser,
 * and what else Medra can add.
 */
@Composable
fun LearningScreen(
  onBack: () -> Unit,
  onOffers: () -> Unit,
  onAdviser: (hired: Boolean) -> Unit,
  modifier: Modifier = Modifier,
  api: LearningApi? = null,
  removals: Removals = Removals.shared,
  onNote: (String) -> Unit = {},
  onNotes: () -> Unit = {},
  onPreferences: () -> Unit = {},
  onConversation: (id: String, agent: String?) -> Unit = { _, _ -> },
) {
  val context = LocalContext.current
  val model: LearningViewModel = viewModel(key = "learning") { learningModel(context, api) }
  val state by model.state.collectAsStateWithLifecycle()
  val flow = rememberPermissionFlow()
  var granted by remember { mutableStateOf(Permissions.granted(context)) }
  LifecycleResumeEffect(Unit) {
    granted = Permissions.granted(context)
    onPauseOrDispose {}
  }
  var editing by rememberSaveable { mutableStateOf<String?>(null) }
  // The signal whose switch was turned off and asks, in place, whether what was kept goes too.
  var askingOff by rememberSaveable { mutableStateOf<String?>(null) }
  val scroll = rememberScrollState()
  val colors = MaterialTheme.colorScheme
  val learning = state.learning
  Column(modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    ScreenTop(stringResource(R.string.learning_title), stringResource(R.string.learning_hint), onBack, dev.medra.app.ui.actions.TopBackScreen.Learning)
    if (learning == null && state.about == null && !state.loading) EmptyState(stringResource(R.string.learning_unreachable), icon = "cloud-off")
    if ((learning != null || state.about != null) && state.nothingKnown) {
      EmptyState(stringResource(R.string.learning_empty), icon = "sprout")
    }
    if (state.about != null) KnownSections(state, model, removals, onNote, onNotes, onPreferences, onConversation)
    else for ((kind, _) in FACT_KINDS) {
      val facts = state.facts.filter { it.kind == kind }
      val forgotten = learning?.forgottenKinds.orEmpty().contains(kind)
      if (facts.isEmpty() && !forgotten) continue
      val kindName = stringResource(factKindName(kind))
      Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Heading(kindName, Modifier.weight(1f))
        if (facts.isNotEmpty()) {
          val plan = removalPlan(RemovalKind.FactKind, removals.settings)
          val title = stringResource(plan.words, kindName)
          val detail = plan.detail?.let { stringResource(it) }
          MedraButton(
            {
              removals.remove(RemovalKind.FactKind, title, detail, hide = { model.hideKind(kind) }, restore = { model.restoreKind(kind) }) { model.forgetKind(kind) }
            },
            label = stringResource(R.string.learning_forget_all),
            description = stringResource(R.string.learning_forget_all_label, kindName),
            variant = ButtonVariant.Ghost,
            size = ButtonSize.Sm,
            modifier = Modifier.testTag("forget-kind-$kind"),
          )
        }
      }
      Card(Modifier.testTag("facts-$kind")) {
        if (forgotten) {
          Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.learning_kind_forgotten), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            MedraButton({ model.allowKind(kind) }, label = stringResource(R.string.learning_allow_again), variant = ButtonVariant.Ghost, size = ButtonSize.Sm, modifier = Modifier.testTag("allow-kind-$kind"))
          }
        }
        facts.forEach { fact ->
          key(fact.id) {
            if (editing == fact.id) {
              FactEditor(fact, onSave = { text -> model.correct(fact, text).also { if (it) editing = null } }, onClose = { editing = null })
            } else {
              FactRow(
                fact,
                onCorrect = { editing = fact.id },
                onForget = {
                  val plan = removalPlan(RemovalKind.Fact, removals.settings)
                  removals.remove(RemovalKind.Fact, context.getString(plan.words, fact.text), plan.detail?.let { context.getString(it) }, hide = { model.hideFact(fact.id) }, restore = { model.restoreFact(fact.id) }) { model.forget(fact.id) }
                },
              )
            }
          }
        }
      }
    }

    // A switch for each signal: on asks Android first, off stops its collector at once.
    val signals = state.signals
    if (signals != null) {
      dev.medra.app.ui.components.FoldedGroup("signals", stringResource(R.string.learning_uses), signals.kinds.count { it.on }, Modifier.padding(top = 8.dp)) {
      Card(Modifier.testTag("signals")) {
        for (kind in SignalKind.entries) {
          val row = signals.kinds.firstOrNull { it.kind == kind.id } ?: continue
          SignalRow(
            kind,
            row.on,
            kind.permission in granted,
            onSwitch = { on ->
              if (on) {
                val turn = model.signalOn(kind)
                flow.ask(turn.needs) { model.finish(turn) }
              } else {
                when (SignalOff.of(row)) {
                  SignalOff.Ask -> askingOff = kind.id
                  is SignalOff.Send -> model.signalOff(kind)
                }
              }
            },
            onAllow = { flow.ask(listOf(kind.permission.id)) { granted = Permissions.granted(context); model.load() } },
            remembered = row.deleteOnOff,
            asking = askingOff == kind.id && row.on,
            retention = row.retentionDays,
            onOff = { delete, remember -> askingOff = null; model.signalOff(kind, delete, remember) },
            onStay = { askingOff = null },
            onForget = { model.forgetOffAnswer(kind) },
          )
        }
      }
      }
    }
    if (learning != null) {
      dev.medra.app.ui.components.FoldedGroup("learners", stringResource(R.string.learning_learns), learning.learners.count { it.on }, Modifier.padding(top = 8.dp)) {
        Card(Modifier.testTag("learners")) {
          learning.learners.forEach { learner ->
            LearnerRowView(learner) { on ->
              if (on) { val turn = model.learnerOn(learner.name); flow.ask(turn.needs) { model.finish(turn) } } else model.learnerOff(learner.name)
            }
          }
        }
      }
    }
    // The adviser: talked to when hired, offered when not.
    val adviserOffered = state.offers?.any { it.kind == "agent" } == true
    if (state.offers != null) {
      Card(Modifier.padding(top = 16.dp)) {
        LinkRow("lightbulb", stringResource(R.string.learning_adviser), stringResource(if (adviserOffered) R.string.learning_adviser_offered else R.string.learning_adviser_hired), "adviser") { onAdviser(!adviserOffered) }
        val more = state.offers.orEmpty().size
        if (more > 0) LinkRow("plus", stringResource(R.string.learning_more_offers), stringResource(R.string.learning_more_offers_count, more), "more-offers", onOffers)
      }
    }
    Outcome(state)
    Box(Modifier.height(24.dp))
  }
}

@Composable
private fun Heading(text: String, modifier: Modifier = Modifier) {
  Text(text, modifier.padding(start = 8.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  Column(modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(vertical = 6.dp).animateContentSize(tween(300, easing = ElasticEase.Out))) { content() }
}

/** A fact kind's name on the phone. */
fun factKindName(kind: String): Int = when (kind) {
  "sleep" -> R.string.fact_kind_sleep
  "routine" -> R.string.fact_kind_routine
  "app" -> R.string.fact_kind_app
  else -> R.string.fact_kind_day
}

fun signalName(kind: SignalKind): Int = when (kind) {
  SignalKind.Screen -> R.string.signal_screen
  SignalKind.AppUse -> R.string.signal_app_use
  SignalKind.Notifications -> R.string.signal_notifications
  SignalKind.Calendar -> R.string.signal_calendar
  SignalKind.Location -> R.string.signal_location
  SignalKind.Points -> R.string.signal_points
  SignalKind.Reading -> R.string.signal_reading
}

/** What a kind needs from Android, in words: its permission, or that it stays inside Medra. */
@Composable
fun signalNeeds(kind: SignalKind): String =
  if (kind.permission == PhonePermission.None) stringResource(R.string.signal_inside_medra)
  else stringResource(R.string.signal_needs, stringResource(permissionName(kind.permission.id)))

fun learnerName(name: String): Int = when (name) {
  "sleep" -> R.string.learner_sleep
  "routines" -> R.string.learner_routines
  "apps" -> R.string.learner_apps
  else -> R.string.learner_day
}

/** How sure a fact is, as a whole percentage. The server gives 0 to 1. */
fun percent(confidence: Double?): Int? = confidence?.let { Math.round((if (it <= 1.0) it * 100 else it)).toInt().coerceIn(0, 100) }

/** One fact: what Medra learned, then where it came from, how sure and when it was last seen, with Corregir and Olvidar. */
@Composable
private fun FactRow(fact: Fact, onCorrect: () -> Unit, onForget: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp).testTag("fact-${fact.id}"), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(fact.text, style = MaterialTheme.typography.bodyLarge)
      val parts = buildList {
        if (fact.corrected) add(stringResource(R.string.learning_corrected)) else fact.from.takeIf { it.isNotBlank() }?.let { add(it) }
        percent(fact.confidence)?.takeUnless { fact.corrected }?.let { add(stringResource(R.string.learning_confidence, it)) }
        fact.lastSeen?.let { add(stringResource(R.string.learning_seen, whenText(it))) }
      }
      if (parts.isNotEmpty()) Meta(parts.joinToString(" · "))
    }
    MedraButton(onCorrect, icon = "pencil", description = stringResource(R.string.learning_correct), variant = ButtonVariant.Ghost, size = ButtonSize.Icon, modifier = Modifier.testTag("fact-correct-${fact.id}"))
    MedraButton(onForget, icon = "eraser", description = stringResource(R.string.learning_forget), variant = ButtonVariant.Ghost, size = ButtonSize.Icon, modifier = Modifier.testTag("fact-forget-${fact.id}"))
  }
}

/** A fact opened in place: its words in a tray, the cross that leaves them and the shared save (docs/DESIGN.md, every editor). */
@Composable
private fun FactEditor(fact: Fact, onSave: suspend (String) -> Boolean, onClose: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  var text by remember(fact.id) { mutableStateOf(fact.text) }
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val focus = remember { FocusRequester() }
  LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
  val field = stringResource(R.string.learning_field)
  Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).testTag("fact-editor-${fact.id}"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    EditorHeader(changed = text.isNotBlank() && text.trim() != fact.text.trim(), onSave = { onSave(text) }, onClose = onClose, tag = "fact")
    BasicTextField(
      text,
      { text = it.replace("\n", " ") },
      Modifier.fillMaxWidth().heightIn(min = 44.dp).background(if (focused) colors.surfaceContainerHigh else colors.surfaceContainer, RoundedCornerShape(14.dp))
        .padding(horizontal = 14.dp, vertical = 12.dp).focusRequester(focus).testTag("fact-field").semantics { contentDescription = field },
      textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
      cursorBrush = SolidColor(colors.onSurface),
      interactionSource = source,
    )
    Meta(stringResource(R.string.learning_correct_hint), Modifier.padding(start = 6.dp, bottom = 6.dp))
  }
}

/**
 * A signal's switch. On on the server but not granted on the phone (the person took the permission back in Android's
 * settings) it says so, with a way to give it again: its collector does not run meanwhile.
 */
@Composable
private fun SignalRow(
  kind: SignalKind,
  on: Boolean,
  granted: Boolean,
  onSwitch: (Boolean) -> Unit,
  onAllow: () -> Unit,
  /** What turning it off does with what was kept, as remembered (true deletes), or null when it asks. */
  remembered: Boolean? = null,
  /** It was switched off and asks, in place, whether what was kept goes too. */
  asking: Boolean = false,
  retention: Int = 0,
  onOff: (delete: Boolean, remember: Boolean) -> Unit = { _, _ -> },
  onStay: () -> Unit = {},
  onForget: () -> Unit = {},
) {
  val colors = MaterialTheme.colorScheme
  val name = stringResource(signalName(kind))
  Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).testTag("signal-${kind.id}")) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Column(Modifier.weight(1f).alpha(if (on) 1f else 0.7f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FadingText(name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
        Meta(signalNeeds(kind))
      }
      MedraSwitch(on, onSwitch, Modifier.testTag("signal-switch-${kind.id}").semantics { contentDescription = name })
    }
    AnimatedVisibility(on && !granted, enter = fadeIn(tween(300)) + expandVertically(tween(500, easing = ElasticEase.Out)), exit = fadeOut(tween(150)) + shrinkVertically(tween(300, easing = ElasticEase.Out))) {
      Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Meta(stringResource(R.string.signal_not_granted), Modifier.weight(1f), color = toneColor(Tone.Warn))
        MedraButton(onAllow, label = stringResource(R.string.signal_allow), variant = ButtonVariant.Ghost, size = ButtonSize.Sm, modifier = Modifier.testTag("signal-allow-${kind.id}"))
      }
    }
    // Off asks in place whether what was kept goes too, once, unless the answer was remembered.
    AnimatedVisibility(asking, enter = fadeIn(tween(300)) + expandVertically(tween(500, easing = ElasticEase.Out)), exit = fadeOut(tween(150)) + shrinkVertically(tween(300, easing = ElasticEase.Out))) {
      OffQuestion(kind, name, retention, onOff, onStay)
    }
    // A remembered answer says what turning it off does, with a way to be asked again.
    AnimatedVisibility(remembered != null && !asking, enter = fadeIn(tween(300)) + expandVertically(tween(500, easing = ElasticEase.Out)), exit = fadeOut(tween(150)) + shrinkVertically(tween(300, easing = ElasticEase.Out))) {
      Row(Modifier.fillMaxWidth().padding(bottom = 2.dp).testTag("signal-remembered-${kind.id}"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Meta(stringResource(if (remembered == true) R.string.signal_off_remembered_delete else R.string.signal_off_remembered_keep), Modifier.weight(1f))
        MedraButton(onForget, label = stringResource(R.string.signal_off_forget), variant = ButtonVariant.Ghost, size = ButtonSize.Sm, modifier = Modifier.testTag("signal-forget-${kind.id}"))
      }
    }
  }
}

/**
 * The question a signal's switch asks as it goes off, in place under its row: whether what was kept goes too, how long it
 * stays otherwise, and "Recordar mi respuesta". Leaving it on is a quiet answer of its own.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun OffQuestion(kind: SignalKind, name: String, retention: Int, onOff: (delete: Boolean, remember: Boolean) -> Unit, onStay: () -> Unit) {
  var remember by rememberSaveable(kind.id) { mutableStateOf(false) }
  val label = stringResource(R.string.signal_off_remember)
  Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp).testTag("signal-off-${kind.id}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(stringResource(R.string.signal_off_question, name.lowercase()), style = MaterialTheme.typography.bodyMedium)
    if (retention > 0) Meta(pluralStringResource(R.plurals.signal_off_keep_hint, retention, retention))
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      MedraSwitch(remember, { remember = it }, Modifier.testTag("signal-off-remember-${kind.id}").semantics { contentDescription = label })
    }
    androidx.compose.foundation.layout.FlowRow(Modifier.padding(start = 0.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      MedraButton({ onOff(true, remember) }, label = stringResource(R.string.signal_off_delete), icon = "trash-2", variant = ButtonVariant.Ghost, size = ButtonSize.Sm, modifier = Modifier.testTag("signal-off-delete-${kind.id}"))
      MedraButton({ onOff(false, remember) }, label = stringResource(R.string.signal_off_keep), icon = "archive", variant = ButtonVariant.Ghost, size = ButtonSize.Sm, modifier = Modifier.testTag("signal-off-keep-${kind.id}"))
      MedraButton(onStay, label = stringResource(R.string.signal_off_stay), icon = "x", variant = ButtonVariant.Ghost, size = ButtonSize.Sm, modifier = Modifier.testTag("signal-off-stay-${kind.id}"))
    }
  }
}

@Composable
private fun LearnerRowView(learner: LearnerRow, onSwitch: (Boolean) -> Unit) {
  val name = stringResource(learnerName(learner.name))
  val reads = learner.signals.mapNotNull { SignalKind.of(it) }.map { stringResource(signalName(it)).lowercase() }.joinToString(", ")
  Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 6.dp).testTag("learner-${learner.name}"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Column(Modifier.weight(1f).alpha(if (learner.on) 1f else 0.7f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      FadingText(name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
      Meta(if (learner.on && !learner.runs) stringResource(R.string.learner_waits, reads) else stringResource(R.string.learner_reads, reads))
    }
    MedraSwitch(learner.on, onSwitch, Modifier.testTag("learner-switch-${learner.name}").semantics { contentDescription = name })
  }
}

@Composable
private fun LinkRow(icon: String, title: String, line: String, tag: String, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp).testTag(tag),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    lucide(icon)?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(title, style = MaterialTheme.typography.bodyLarge)
      Text(line, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
    lucide("chevron-right")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
  }
}
