package dev.medra.app.ui.agents

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.Agent
import dev.medra.app.settings.PickerSettings
import dev.medra.app.ui.components.PickerItem
import dev.medra.app.ui.components.PickerSearch
import dev.medra.app.ui.components.SearchPicker
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.render.Meta

/** Whether choosing among [count] agents takes the searchable picker: a list longer than [PickerSettings.chipsUpTo] does. */
fun agentsNeedPicker(count: Int, settings: PickerSettings): Boolean = count > settings.chipsUpTo

/**
 * Choosing which of the person's agents get something (a connector), the one chooser for it. A few agents are chips in a
 * row, each on or off; once the list grows past [PickerSettings.chipsUpTo] it is the searchable picker every long list
 * uses, picking several, whose tray names the ones chosen.
 */
@Composable
internal fun AgentChooser(label: String, agents: List<Agent>, chosen: Collection<String>, onAgent: (String, Boolean) -> Unit, tag: String, settings: PickerSettings) {
  if (!agentsNeedPicker(agents.size, settings)) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Meta(label)
      FlowRow(Modifier.testTag("$tag-chips"), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        agents.forEach { agent -> AgentChip(agent.name, agent.id in chosen, "$tag-${agent.id}") { onAgent(agent.id, it) } }
      }
    }
    return
  }
  var query by rememberSaveable(tag) { mutableStateOf("") }
  var open by rememberSaveable(tag) { mutableStateOf(false) }
  val items = agents.map { PickerItem(it.id, it.name, it.role.ifBlank { null }, listOf(it.role)) }
  val names = agents.filter { it.id in chosen }.map { it.name }
  SearchPicker(
    label = label,
    items = PickerSearch.filter(query, items),
    chosen = null,
    chosenTitle = names.joinToString(", ").ifEmpty { null },
    query = query,
    onQuery = { query = it },
    open = open,
    onOpen = { open = it },
    onPick = { id -> onAgent(id, id !in chosen) },
    many = chosen.toSet(),
    placeholder = stringResource(R.string.agents_choose_none),
    searchLabel = stringResource(R.string.agents_search),
    tag = tag,
    settings = settings,
  )
}

/** One agent that can be given something: chosen is the fill tone, as a choice is elsewhere. */
@Composable
private fun AgentChip(label: String, chosen: Boolean, tag: String, onChange: (Boolean) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val fill by animateColorAsState(if (chosen) colors.primary else colors.surfaceContainer, LocalMotion.current.open(), label = "chip")
  val ink by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurfaceVariant, LocalMotion.current.open(), label = "chipInk")
  Box(
    Modifier.height(34.dp).clip(CircleShape).background(fill).toggleable(chosen, role = Role.Checkbox, onValueChange = onChange).padding(horizontal = 14.dp).testTag(tag),
    contentAlignment = Alignment.Center,
  ) {
    Text(label, style = MaterialTheme.typography.labelLarge, color = ink)
  }
}
