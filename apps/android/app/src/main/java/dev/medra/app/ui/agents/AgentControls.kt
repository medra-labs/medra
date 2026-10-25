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
import dev.medra.app.data.MedraApp
import dev.medra.app.data.UseKind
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
 * The terms of an agent, in the card that opens for it: how long the hire lasts and how much it does without asking, and
 * what it can use of each kind (apps, skills, connections), each folded into one line ([UseList]). What can be done with
 * the agent (talk, pause, let go...) is under the card's gear.
 */
@Composable
fun AgentControls(
  agent: Agent,
  settings: AgentsSettings,
  onTerms: (autonomy: String?, days: Int?, changeTerm: Boolean) -> Unit,
  modifier: Modifier = Modifier,
  /** Everything of each kind the person has, to give the agent or take away. */
  uses: Map<UseKind, List<UseItem>> = emptyMap(),
  /** Where a change goes: the kind, the key (null for every other one) and the level (null takes it away); true once the server kept it. */
  onUse: suspend (UseKind, String?, String?) -> Boolean = { _, _, _ -> false },
  /** Opens one thing the agent has, to change it: a skill in its editor, an MCP server on its page. */
  onOpenUse: (UseKind, String) -> Unit = { _, _ -> },
  /** The phone actions it has, with Siempre, Preguntar or Nunca; null until read, and left out when it has none. */
  tools: List<dev.medra.app.data.AgentTool>? = null,
  /** Where the person's choice for one goes (null gives it back); true once the server read it back. */
  onTool: suspend (String, String?) -> Boolean = { _, _ -> false },
) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    // The agent that is always there has no terms.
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
    // What it can use of each kind, as the server keeps it; a kind an older server does not send is left out.
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      for (kind in UseKind.entries) {
        agent.given(kind)?.let { given -> AgentUse(kind, given, uses[kind].orEmpty(), onSet = { key, level -> onUse(kind, key, level) }, onEdit = { onOpenUse(kind, it) }) }
      }
      if (!tools.isNullOrEmpty()) ToolList(tools, onSet = onTool)
    }
  }
}

@Composable
private fun termLabel(option: TermOption, agent: Agent): String =
  when (option.key) {
    "days" -> (option.days ?: 0).let { pluralStringResource(R.plurals.agent_term_days, it, it) }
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

/** The person's apps as things an agent can be given. */
fun appItems(apps: List<MedraApp>): List<UseItem> = apps.map { UseItem(it.id, it.name, it.icon) }
