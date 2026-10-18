package dev.medra.app.ui.agents

import androidx.compose.animation.AnimatedVisibility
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
 * What can be done to an agent, in the card that opens for it. Talk is a button; pausing and letting go ask in their own
 * square (a ConfirmButton) instead of with a second screen, and resuming is an action button that says how it went. Letting
 * go also says what it means, in a line under the controls while the question is out.
 *
 * Each change reports whether it worked. The card's own agent changes at once when the list is read again, so what the
 * controls show (talk, pause or resume) waits until the button that made the change has shown its outcome.
 */
@Composable
fun AgentControls(
  agent: Agent,
  onTalk: () -> Unit,
  onPause: suspend () -> Boolean,
  onResume: suspend () -> Boolean,
  onLetGo: suspend () -> Boolean,
  modifier: Modifier = Modifier,
) {
  var busy by remember { mutableStateOf(false) }
  var asking by remember { mutableStateOf(false) }
  // What the controls show, held while a button is away from rest so its outcome is not cut off by the change it made.
  var paused by remember { mutableStateOf(agent.paused) }
  LaunchedEffect(agent.paused, busy) { if (!busy) paused = agent.paused }
  Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      if (!paused) MedraButton(onTalk, label = stringResource(R.string.talk), icon = "message-circle")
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
    variant = ActionVariant.Ghost,
    action = onHire,
  )
}
