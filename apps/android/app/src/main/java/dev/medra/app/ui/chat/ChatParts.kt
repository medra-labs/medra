package dev.medra.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.AssistantEvent
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.components.TextMorph
import dev.medra.app.ui.feedback.AnimatedList
import dev.medra.app.ui.feedback.TimelineItem
import dev.medra.app.ui.feedback.glass
import dev.medra.app.ui.components.TwoAnswers
import dev.medra.app.ui.motion.Disclosure
import dev.medra.app.ui.motion.EaseEmphasized
import dev.medra.app.ui.motion.LocalContainerMotion
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.tweenOrSnap
import dev.medra.app.ui.motion.ShimmerText
import dev.medra.app.ui.motion.close
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import androidx.compose.foundation.shape.CircleShape

/**
 * The steps an answer took, in one line that opens (elastic-ui's ChatTool). It says what was done ("Took 3 steps", or
 * the step itself when there was one) and opens to each of them. A step that failed says so as quietly: the answer goes
 * on without it. The step still running is not here but the shimmering line under the answer's first words.
 */
@Composable
fun StepsCompartment(steps: List<ChatStep>, modifier: Modifier = Modifier) {
  val motion = LocalMotion.current
  val done = finishedSteps(steps)
  val startOpen = LocalChatSettings.current.stepsOpen
  var open by rememberSaveable { mutableStateOf(startOpen) }
  val colors = MaterialTheme.colorScheme
  AnimatedVisibility(done.isNotEmpty(), modifier, enter = expandVertically(motion.open()) + fadeIn(motion.open()), exit = shrinkVertically(motion.close()) + fadeOut(motion.close())) {
    Column {
      // Only a line that holds more than its own words opens.
      val expandable = done.size > 1 || done.any { it.state == StepState.Error || it.children.isNotEmpty() }
      // One step that failed says so on its own line, so the failure shows before the line is opened.
      val only = done.singleOrNull()
      // One step that holds others (an app made) is the line itself, and opens straight to what it holds: its own line
      // inside would say the same words again.
      val inner = only?.takeIf { it.children.isNotEmpty() && it.helper == null }
      val listed = inner?.children ?: done
      val label = if (only == null) pluralStringResource(R.plurals.steps_taken, done.size, done.size)
      else if (only.state == StepState.Error) "${only.label} · ${stringResource(failedWords(only.why))}"
      else if (inner != null) "${only.label} · ${pluralStringResource(R.plurals.steps_nested, inner.children.size, inner.children.size)}"
      else only.label
      val turn by animateFloatAsState(if (open && expandable) 90f else 0f, motion.tweenOrSnap(LocalContainerMotion.current.disclosureOpenMillis, 0, EaseEmphasized), label = "chevron")
      Row(
        Modifier.heightIn(min = 40.dp).let { if (expandable) it.pressTone(CircleShape, role = Role.Button) { open = !open } else it },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        TextMorph(label, MaterialTheme.typography.labelMedium, color = if (done.size == 1 && done.first().state == StepState.Error) colors.error else colors.onSurfaceVariant)
        if (expandable) lucide("chevron-right")?.let { Icon(it, null, Modifier.size(14.dp).rotate(turn), tint = colors.outline) }
      }
      Disclosure(open && expandable) {
        // What was done sits on glass, so the aurora behind it comes through; each step is a node on one line, and a step
        // that is added or goes finds its place the way the list's items do.
        Column(Modifier.padding(bottom = 4.dp).glass(RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp)) {
          AnimatedList(listed.indices.toList(), key = { it }) { i ->
            val step = listed.getOrNull(i)
            if (step != null) {
              TimelineItem(last = i == listed.lastIndex) {
                if (step.children.isEmpty()) StepLine(step) else NestedSteps(step)
              }
            }
          }
        }
      }
    }
  }
}

@Composable
internal fun StepLine(step: ChatStep, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  // A failure that says why goes under the step's own words, so a narrow line never cuts the step's name to make room for it.
  if (step.state == StepState.Error && step.why != null) {
    Column(modifier) {
      FadingText(step.label, Modifier, MaterialTheme.typography.bodyMedium, colors.error)
      Text(stringResource(failedWords(step.why)), style = MaterialTheme.typography.bodySmall, color = colors.outline)
    }
    return
  }
  Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    FadingText(step.label, Modifier.weight(1f, fill = false), MaterialTheme.typography.bodyMedium, if (step.state == StepState.Error) colors.error else colors.onSurfaceVariant)
    if (step.state == StepState.Error) Text(stringResource(failedWords(step.why)), style = MaterialTheme.typography.bodyMedium, color = colors.outline)
  }
}

/** What a failed step's line adds: why it failed when the backend said ([ChatStep.why]), or that it did not work. */
internal fun failedWords(why: String?): Int = when (why) {
  "steps" -> R.string.step_failed_steps
  "timeout" -> R.string.step_failed_timeout
  else -> R.string.step_failed
}

/**
 * A step that handed work to a sub-agent (the app maker): its own line opens to the sub-agent's steps, indented under it,
 * so the line of work stays one line until the person wants to see inside it.
 */
@Composable
private fun NestedSteps(step: ChatStep) {
  val motion = LocalMotion.current
  var open by rememberSaveable(step.label) { mutableStateOf(false) }
  val turn by animateFloatAsState(if (open) 90f else 0f, motion.tweenOrSnap(LocalContainerMotion.current.disclosureOpenMillis, 0, EaseEmphasized), label = "nested chevron")
  Column {
    Row(Modifier.pressTone(RoundedCornerShape(8.dp), role = Role.Button) { open = !open }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      StepLine(step, Modifier.weight(1f, fill = false))
      Text(pluralStringResource(R.plurals.steps_nested, step.children.size, step.children.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
      lucide("chevron-right")?.let { Icon(it, null, Modifier.size(12.dp).rotate(turn), tint = MaterialTheme.colorScheme.outline) }
    }
    Disclosure(open) {
      Column(Modifier.padding(start = 12.dp, top = 6.dp)) {
        step.children.forEachIndexed { i, child -> TimelineItem(last = i == step.children.lastIndex) { StepLine(child) } }
      }
    }
  }
}
