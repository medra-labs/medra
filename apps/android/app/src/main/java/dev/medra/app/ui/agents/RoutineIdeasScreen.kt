package dev.medra.app.ui.agents

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.CardNeed
import dev.medra.app.data.Routine
import dev.medra.app.data.RoutineIdea
import dev.medra.app.ui.actions.ActionButton
import dev.medra.app.ui.actions.TopBack
import dev.medra.app.ui.actions.TopBackScreen
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.Disclosure
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.close
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.EmptyState
import dev.medra.app.ui.render.toneColor

/**
 * "Ideas de rutinas" (docs/PLATFORM.md, "Setting up without a terminal"): every template, what works now first, then what
 * is one step away with what turning it on unlocks, then the rest. An idea opens in place with a picker for each of its
 * slots and is saved as a draft that stays off until the person turns it on in its card ([onMade]).
 */
@Composable
fun RoutineIdeasScreen(
  onBack: () -> Unit,
  onMade: (Routine) -> Unit,
  modifier: Modifier = Modifier,
  onOpenInApp: (FixPlace) -> Unit = {},
) {
  val context = LocalContext.current
  val viewModel: RoutineIdeasViewModel = viewModel(key = "routine-ideas") { RoutineIdeasViewModel(IdeasApi.of(context)) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val fix = rememberFix(onOpenInApp)
  // Each time the screen comes to the front, first time included: back from a setting, the ideas follow what changed.
  LifecycleResumeEffect(viewModel) {
    viewModel.load()
    onPauseOrDispose {}
  }
  val scroll = rememberScrollState()
  Column(modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) { TopBack(TopBackScreen.RoutineIdeas, onBack, gap = 0.dp) }
    Text(stringResource(R.string.ideas_title), Modifier.padding(start = 8.dp, top = 4.dp, bottom = 8.dp), style = MaterialTheme.typography.headlineMedium)
    val ideas = state.ideas
    if (ideas == null && !state.loading) EmptyState(stringResource(R.string.ideas_unreachable), icon = "cloud-off")
    if (ideas != null && ideas.none { it.state != "broken" }) EmptyState(stringResource(R.string.ideas_empty), icon = "lightbulb")
    val groups = ideaGroups(ideas.orEmpty())
    listOf(R.string.ideas_works to groups.works, R.string.ideas_one_away to groups.oneAway, R.string.ideas_more to groups.more).forEach { (title, list) ->
      if (list.isNotEmpty()) {
        Text(stringResource(title), Modifier.padding(start = 8.dp, top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        list.forEach { idea ->
          IdeaCard(
            idea,
            open = state.open == idea.id,
            state = state,
            problems = if (state.open == idea.id) viewModel.problems(idea) else emptyMap(),
            onToggle = { viewModel.toggle(idea.id) },
            onSet = { slot, value -> viewModel.set(idea.id, slot, value) },
            onSave = { viewModel.save(idea.id).await()?.also(onMade) != null },
            onFix = fix,
          )
        }
      }
    }
    Box(Modifier.padding(bottom = 24.dp))
  }
}

/**
 * One idea: its name and what it does, what it still needs with the way to turn each on (and, one step away, how many ideas
 * that unlocks), and, opened in place, its slots and "Guardar como borrador".
 */
@Composable
private fun IdeaCard(
  idea: RoutineIdea,
  open: Boolean,
  state: IdeasState,
  problems: Map<String, SlotProblem>,
  onToggle: () -> Unit,
  onSet: (String, kotlinx.serialization.json.JsonElement?) -> Unit,
  onSave: suspend () -> Boolean,
  onFix: (FixPlace) -> Unit,
) {
  val motion = LocalMotion.current
  val here = madeHere(idea)
  Column(
    Modifier.fillMaxWidth().animateContentSize(if (open) motion.open() else motion.close()).clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(14.dp).testTag("idea-${idea.id}"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).then(if (here) Modifier.pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onToggle) else Modifier).padding(horizontal = 4.dp, vertical = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(idea.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
        if (idea.about.isNotBlank()) Text(idea.about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      if (here) lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      if (!here) Meta(stringResource(R.string.ideas_elsewhere))
      idea.missingSaid.forEach { m -> NeedLine(CardNeed(need = m.need, where = m.where, text = m.text, fix = m.fix), blocking = true, onFix = onFix) }
      idea.unlocks?.takeIf { it.count > 1 }?.let { Meta(stringResource(R.string.ideas_unlocks, it.count)) }
    }
    if (here) {
      Disclosure(open) {
        Column(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          val values = state.values[idea.id].orEmpty()
          idea.slots.forEach { slot ->
            SlotField(slot, values[slot.name], problems[slot.name], state.choices, state.places, idea.data) { onSet(slot.name, it) }
          }
          Meta(stringResource(R.string.ideas_draft_hint))
          ActionButton(
            label = stringResource(R.string.ideas_save),
            workingLabel = stringResource(R.string.ideas_saving),
            doneLabel = stringResource(R.string.ideas_saved),
            errorLabel = stringResource(R.string.ideas_save_failed),
            icon = "check",
            enabled = problems.isEmpty(),
            action = onSave,
          )
          state.refused?.let { Meta(stringResource(R.string.routine_refused, it), color = toneColor(Tone.Danger)) }
        }
      }
    }
  }
}
