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
import dev.medra.app.data.AppAccess
import dev.medra.app.data.AppLevel
import dev.medra.app.data.MedraApp
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.pluralStringResource
import dev.medra.app.ui.actions.StatusText
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.motion.close
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import dev.medra.app.ui.render.lucide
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
  /** The person's apps, to set the agent's level in each, and where a level goes: true once the server kept it. */
  apps: List<MedraApp> = emptyList(),
  onLevel: suspend (String, AppLevel) -> Boolean = { _, _ -> false },
) {
  var busy by remember { mutableStateOf(false) }
  var asking by remember { mutableStateOf(false) }
  // What the controls show, held while a button is away from rest so its outcome is not cut off by the change it made.
  var paused by remember { mutableStateOf(agent.paused) }
  LaunchedEffect(agent.paused, busy) { if (!busy) paused = agent.paused }
  Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    // The terms open in the same card: how long the hire lasts, and how much it does without asking. The agent that is
    // always there has no terms.
    if (!agent.core) {
      ToneChoice(
        stringResource(R.string.agent_term_label),
        termOptions(agent).map { o -> termLabel(o, agent) to o.selected },
      ) { i -> termOptions(agent)[i].let { if (termChange(it)) onTerms(null, it.days, true) } }
      ToneChoice(
        stringResource(R.string.agent_autonomy_label),
        settings.autonomyModes.map { autonomyLabel(it) to (it == agent.autonomy) },
      ) { i -> settings.autonomyModes[i].let { if (it != agent.autonomy) onTerms(it, null, false) } }
    }
    // Its level in each of the person's apps, as the server keeps it.
    agent.access?.let { AppAccessList(it, apps, onLevel) }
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

/**
 * "Acceso a apps": the person's apps, each with the agent's level in it ([access], as the server keeps it). A tap on an app
 * opens its three levels in place under it (nothing, read, read and change); choosing one sends it, the row says it is
 * saving, and the level it then shows is the one the server read back. Only one app is open at a time.
 */
@Composable
fun AppAccessList(access: AppAccess, apps: List<MedraApp>, onLevel: suspend (String, AppLevel) -> Boolean, modifier: Modifier = Modifier) {
  var open by remember { mutableStateOf<String?>(null) }
  var saving by remember { mutableStateOf<Pair<String, AppLevel>?>(null) }
  var failed by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Meta(stringResource(R.string.agent_access_label), Modifier.padding(bottom = 4.dp))
    if (apps.isEmpty()) Meta(stringResource(R.string.agent_apps_none))
    for (app in apps) {
      val pending = saving?.takeIf { it.first == app.id }?.second
      AppAccessRow(
        app,
        level = access.level(app.id),
        pending = pending,
        failed = failed == app.id,
        open = open == app.id,
        onToggle = { open = if (open == app.id) null else app.id },
        onChoose = { level ->
          if (level != access.level(app.id) && saving == null) {
            saving = app.id to level
            failed = null
            scope.launch {
              val kept = onLevel(app.id, level)
              saving = null
              if (kept) open = null else failed = app.id
            }
          }
        },
      )
    }
  }
}

/** The words for a level, the same everywhere a level is shown. */
@Composable
fun levelLabel(level: AppLevel): String =
  when (level) {
    AppLevel.None -> stringResource(R.string.agent_level_none)
    AppLevel.Read -> stringResource(R.string.agent_level_read)
    AppLevel.Change -> stringResource(R.string.agent_level_change)
  }

/** One app in "Acceso a apps": its icon, its name and the level, which opens into the three levels to choose from. */
@Composable
private fun AppAccessRow(app: MedraApp, level: AppLevel, pending: AppLevel?, failed: Boolean, open: Boolean, onToggle: () -> Unit, onChoose: (AppLevel) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  Column(Modifier.fillMaxWidth().animateContentSize(if (open) motion.open() else motion.close())) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).pressTone(RoundedCornerShape(12.dp), role = Role.Button, onClick = onToggle)
        .padding(horizontal = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      lucide(app.icon)?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
      FadingText(app.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
      if (pending != null) {
        StatusText(stringResource(R.string.agent_level_saving), working = true, style = MaterialTheme.typography.labelMedium)
      } else {
        Text(levelLabel(level), style = MaterialTheme.typography.labelMedium, color = if (level == AppLevel.None) colors.outline else colors.onSurfaceVariant)
      }
    }
    if (failed) StatusText(stringResource(R.string.agent_level_failed), error = true, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 32.dp))
    AnimatedVisibility(open, enter = disclosureIn(), exit = disclosureOut()) {
      LevelChoice(pending ?: level, Modifier.padding(start = 32.dp, top = 2.dp, bottom = 8.dp), onChoose)
    }
  }
}

/** The three levels as pills, the chosen one in the strong tone, as [ToneChoice] draws a choice. */
@Composable
fun LevelChoice(level: AppLevel, modifier: Modifier = Modifier, onChoose: (AppLevel) -> Unit) {
  val colors = MaterialTheme.colorScheme
  FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    AppLevel.entries.forEach { option ->
      val chosen = option == level
      val fill by animateColorAsState(if (chosen) colors.primary else colors.surfaceContainer, LocalMotion.current.open(), label = "level")
      val ink by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurfaceVariant, LocalMotion.current.open(), label = "levelInk")
      Box(
        Modifier.height(34.dp).clip(CircleShape).background(fill).pressTone(CircleShape, role = Role.RadioButton) { onChoose(option) }.semantics { selected = chosen }.padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(levelLabel(option), style = MaterialTheme.typography.labelLarge, color = ink)
      }
    }
  }
}

/**
 * The apps to give an agent as it is hired, folded into one quiet line ("Acceso a apps · 2 apps") that opens in place into
 * the same list as its card. [levels] are the choices so far, every app starting at nothing, which is what a hire has
 * until the person gives it an app.
 */
@Composable
fun HireAccess(levels: Map<String, AppLevel>, apps: List<MedraApp>, onChange: (Map<String, AppLevel>) -> Unit, modifier: Modifier = Modifier) {
  if (apps.isEmpty()) return
  var open by remember { mutableStateOf(false) }
  val given = apps.count { (levels[it.id] ?: AppLevel.None) != AppLevel.None }
  val motion = LocalMotion.current
  Column(modifier.fillMaxWidth().animateContentSize(if (open) motion.open() else motion.close())) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = 40.dp).clip(RoundedCornerShape(12.dp)).pressTone(RoundedCornerShape(12.dp), role = Role.Button) { open = !open }.padding(horizontal = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Meta(stringResource(R.string.agent_access_label), Modifier.weight(1f))
      Text(
        if (given == 0) stringResource(R.string.agent_access_given_none) else pluralStringResource(R.plurals.agent_access_given, given, given),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    AnimatedVisibility(open, enter = disclosureIn(), exit = disclosureOut()) {
      AppAccessList(AppAccess(levels), apps, onLevel = { app, level -> onChange(levels + (app to level)); true }, Modifier.padding(top = 6.dp))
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
