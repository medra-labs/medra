package dev.medra.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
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
      val expandable = done.size > 1 || done.any { it.state == StepState.Error }
      val label = if (done.size == 1) done.first().label else stringResource(R.string.steps_taken, done.size)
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
          AnimatedList(done.indices.toList(), key = { it }) { i ->
            val step = done.getOrNull(i)
            if (step != null) {
              TimelineItem(last = i == done.lastIndex) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  FadingText(step.label, Modifier.weight(1f, fill = false), MaterialTheme.typography.bodyMedium, if (step.state == StepState.Error) colors.error else colors.onSurfaceVariant)
                  if (step.state == StepState.Error) Text(stringResource(R.string.step_failed), style = MaterialTheme.typography.bodyMedium, color = colors.outline)
                }
              }
            }
          }
        }
      }
    }
  }
}

/**
 * A change the assistant proposes and the person decides on before anything runs (elastic-ui's ChatProposal): what it
 * would do, the details it would do it with, and the two answers. Once answered it quiets into a line, shimmering while
 * what was allowed still runs, so what was decided stays in the thread. The backend's approval has no way to edit the
 * details first, so there is no Edit.
 */
@Composable
fun Proposal(ask: AssistantEvent.Ask?, answered: Answered?, working: Boolean, onAnswer: (Boolean) -> Unit, modifier: Modifier = Modifier) {
  val motion = LocalMotion.current
  val colors = MaterialTheme.colorScheme
  // The card keeps its words while it folds away.
  var last by remember { mutableStateOf(ask) }
  if (ask != null) last = ask
  val title = ask?.title ?: answered?.title ?: last?.title ?: return
  val deciding = ask != null
  val details = remember(last?.detail) { detailsOf(last?.detail.orEmpty()) }
  val fill by animateColorAsState(if (deciding) colors.surfaceVariant else Color.Transparent, motion.open(), label = "proposal")
  Column(modifier.fillMaxWidth().background(fill, RoundedCornerShape(22.dp)).padding(if (deciding) 16.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
    if (answered?.allowed == true && working) ShimmerText(title, style = MaterialTheme.typography.bodyMedium)
    else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(title, style = if (deciding) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium, color = if (deciding) colors.onSurface else colors.onSurfaceVariant)
      if (answered != null && !answered.allowed) Text(stringResource(R.string.not_now), style = MaterialTheme.typography.labelMedium, color = colors.outline)
    }
    AnimatedVisibility(deciding && details.isNotEmpty(), enter = expandVertically(motion.open()) + fadeIn(motion.open()), exit = shrinkVertically(motion.close()) + fadeOut(motion.close())) {
      Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        details.forEach { detail ->
          Column {
            Text(detail.key, style = MaterialTheme.typography.labelSmall, color = colors.outline)
            Text(detail.value, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 4)
          }
        }
      }
    }
    AnimatedVisibility(deciding, enter = expandVertically(motion.open()) + fadeIn(motion.open()), exit = shrinkVertically(motion.close()) + fadeOut(motion.close())) {
      Column(Modifier.padding(top = 10.dp)) { TwoAnswers(stringResource(R.string.allow), stringResource(R.string.not_now), { onAnswer(true) }, { onAnswer(false) }) }
    }
  }
}

/**
 * An offer at the end of an answer (docs/DESIGN.md, Conversation): a skill, a mini-app or a connection, saying what it
 * reads and what it unlocks, with "Make it" and "Not now". Made, it quiets into a line. Turned down, it folds away
 * and is not offered again.
 */
@Composable
fun OfferCard(offer: ChatOffer, onAnswer: (Boolean) -> Unit, modifier: Modifier = Modifier) {
  val motion = LocalMotion.current
  val colors = MaterialTheme.colorScheme
  val offered = offer.state == OfferState.Offered
  val fill by animateColorAsState(if (offered) colors.surfaceVariant else Color.Transparent, motion.open(), label = "offer")
  AnimatedVisibility(offer.state != OfferState.Declined, modifier, enter = expandVertically(motion.open()) + fadeIn(motion.open()), exit = shrinkVertically(motion.close()) + fadeOut(motion.close())) {
    Column(Modifier.fillMaxWidth().background(fill, RoundedCornerShape(22.dp)).padding(if (offered) 16.dp else 0.dp)) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(offer.title, style = if (offered) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium, color = if (offered) colors.onSurface else colors.onSurfaceVariant)
        if (!offered) Text(stringResource(R.string.offer_made), style = MaterialTheme.typography.labelMedium, color = colors.outline)
      }
      AnimatedVisibility(offered, enter = expandVertically(motion.open()) + fadeIn(motion.open()), exit = shrinkVertically(motion.close()) + fadeOut(motion.close())) {
        Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (offer.reads.isNotBlank()) Text(stringResource(R.string.offer_reads, offer.reads), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            if (offer.unlocks.isNotBlank()) Text(stringResource(R.string.offer_unlocks, offer.unlocks), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
          }
          TwoAnswers(stringResource(R.string.make_it), stringResource(R.string.not_now), { onAnswer(true) }, { onAnswer(false) })
        }
      }
    }
  }
}
