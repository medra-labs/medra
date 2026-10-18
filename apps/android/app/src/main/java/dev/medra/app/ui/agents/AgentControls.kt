package dev.medra.app.ui.agents

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.Agent
import dev.medra.app.ui.actions.ActionButton
import dev.medra.app.ui.actions.ActionVariant
import dev.medra.app.ui.actions.ConfirmButton
import dev.medra.app.ui.actions.ConfirmTone
import dev.medra.app.ui.actions.Glyph
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.disclosureIn
import dev.medra.app.ui.actions.disclosureOut

/**
 * What can be done to an agent, in the card that opens for it. Talking is in the card's header; pausing and letting go ask in their own
 * square (a ConfirmButton) instead of with a second screen, and resuming is an action button that says how it went. Letting
 * go also says what it means, in a line under the controls while the question is out.
 *
 * Each change reports whether it worked. The card's own agent changes at once when the list is read again, so what the
 * controls show (talk, pause or resume) waits until the button that made the change has shown its outcome.
 */
@Composable
fun AgentControls(
  agent: Agent,
  settings: AgentsSettings,
  onPause: suspend () -> Boolean,
  onResume: suspend () -> Boolean,
  onLetGo: suspend () -> Boolean,
  onTerms: (autonomy: String?, days: Int?, changeTerm: Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  var busy by remember { mutableStateOf(false) }
  var asking by remember { mutableStateOf(false) }
  // What the controls show, held while a button is away from rest so its outcome is not cut off by the change it made.
  var paused by remember { mutableStateOf(agent.paused) }
  LaunchedEffect(agent.paused, busy) { if (!busy) paused = agent.paused }
  Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    // The terms open in the same card: how long the hire lasts, and how much it does without asking.
    ToneChoice(
      stringResource(R.string.agent_term_label),
      termOptions(agent).map { o -> termLabel(o, agent) to o.selected },
    ) { i -> termOptions(agent)[i].let { if (termChange(it)) onTerms(null, it.days, true) } }
    ToneChoice(
      stringResource(R.string.agent_autonomy_label),
      settings.autonomyModes.map { autonomyLabel(it) to (it == agent.autonomy) },
    ) { i -> settings.autonomyModes[i].let { if (it != agent.autonomy) onTerms(it, null, false) } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      if (!agent.core) {
        if (paused) {
          ActionButton(
            label = stringResource(R.string.resume),
            workingLabel = stringResource(R.string.resuming),
            doneLabel = stringResource(R.string.resume_done),
            errorLabel = stringResource(R.string.resume_failed),
            icon = "play",
            onBusy = { busy = it },
            action = onResume,
          )
        } else {
          ConfirmButton(
            label = stringResource(R.string.pause),
            confirmLabel = stringResource(R.string.pause),
            cancelLabel = stringResource(R.string.cancel),
            tone = ConfirmTone.Neutral,
            glyph = { _, color, m -> Glyph("pause", color, m, size = 18.dp) },
            onBusy = { busy = it },
            action = onPause,
          )
        }
        ConfirmButton(
          label = stringResource(R.string.let_go),
          confirmLabel = stringResource(R.string.let_go),
          cancelLabel = stringResource(R.string.keep),
          onAsking = { asking = it },
          onBusy = { busy = it },
          action = onLetGo,
        )
      }
    }
    AnimatedVisibility(asking, enter = disclosureIn(), exit = disclosureOut()) {
      Text(stringResource(R.string.agent_let_go_confirm, agent.name), Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.bodyMedium)
    }
  }
}

@Composable
private fun termLabel(option: TermOption, agent: Agent): String =
  when (option.key) {
    "days" -> stringResource(R.string.agent_term_days, option.days ?: 0)
    "until" -> day(agent.ends)?.let { stringResource(R.string.agent_term_until, it) } ?: stringResource(R.string.agent_term_open)
    else -> stringResource(R.string.agent_term_open)
  }

@Composable
private fun autonomyLabel(mode: String): String =
  when (mode) {
    "ask" -> stringResource(R.string.agent_autonomy_ask)
    "act" -> stringResource(R.string.agent_autonomy_act)
    else -> mode
  }

/** A small choice among a few words, as pills: the chosen one takes the strong tone and the tone moves when the choice does. */
@Composable
fun ToneChoice(label: String, options: List<Pair<String, Boolean>>, modifier: Modifier = Modifier, onChoose: (Int) -> Unit) {
  val colors = MaterialTheme.colorScheme
  Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Meta(label)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      options.forEachIndexed { i, (text, selected) ->
        val fill by animateColorAsState(if (selected) colors.primary else colors.surfaceContainer, LocalMotion.current.open(), label = "choice")
        val ink by animateColorAsState(if (selected) colors.onPrimary else colors.onSurfaceVariant, LocalMotion.current.open(), label = "choiceInk")
        Box(Modifier.height(34.dp).clip(CircleShape).background(fill).pressTone(CircleShape, role = Role.RadioButton) { onChoose(i) }.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
          Text(text, style = MaterialTheme.typography.labelLarge, color = ink)
        }
      }
    }
  }
}

/** An agent that could be hired: one action, which hires it where it is and says how it went. */
@Composable
fun HireButton(onHire: suspend () -> Boolean, modifier: Modifier = Modifier) {
  ActionButton(
    label = stringResource(R.string.hire),
    workingLabel = stringResource(R.string.hiring),
    doneLabel = stringResource(R.string.hire_done),
    errorLabel = stringResource(R.string.hire_failed),
    modifier = modifier,
    icon = "user-plus",
    variant = ActionVariant.Solid,
    action = onHire,
  )
}
