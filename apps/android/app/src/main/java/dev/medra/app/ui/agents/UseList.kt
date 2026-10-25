package dev.medra.app.ui.agents

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.Given
import dev.medra.app.data.AgentTool
import dev.medra.app.data.TOOL_PERMISSIONS
import dev.medra.app.data.UseKind
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.StatusText
import dev.medra.app.ui.actions.disclosureIn
import dev.medra.app.ui.actions.disclosureOut
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.components.PickerItem
import dev.medra.app.ui.components.PickerSearch
import dev.medra.app.ui.components.SearchPicker
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MenuItem
import dev.medra.app.ui.motion.PopoverAlign
import dev.medra.app.ui.motion.PopoverMenu
import dev.medra.app.ui.motion.close
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.launch

/** One thing of a kind an agent can be given: its [key] as the server names it, the words for it, its icon and a quieter line. */
data class UseItem(val key: String, val title: String, val icon: String? = null, val line: String? = null)

/** The key of the row for every other thing, while it saves or after it failed. */
private const val OTHERS = "\u0000others"

/**
 * What an agent can use of one [kind] (apps, skills, connections), the one component every kind and every place goes through
 * (the agent's card, hiring): Android's and iOS's permission screens, folded into one line that says the level of every
 * other thing and how many exceptions there are ("Acceso a apps · Leer · 2 excepciones"). Open, the first row is "Todas
 * las demás" with its level in sight; the exceptions follow, each with the same choice in sight, one tap from its levels and
 * "Como las demás", which takes it away; "Añadir" opens the searchable picker with the rest. A choice is sent through
 * [onSet] (a null key is every other thing, a null level takes an exception away): the row says it is saving, and what it
 * then shows is [given] as the server read it back, or a line that says it was not kept.
 */
@Composable
fun UseList(
  kind: UseKind,
  given: Given,
  items: List<UseItem>,
  onSet: suspend (key: String?, level: String?) -> Boolean,
  modifier: Modifier = Modifier,
  startOpen: Boolean = false,
) {
  var open by remember { mutableStateOf(startOpen) }
  var adding by remember { mutableStateOf(false) }
  var query by remember { mutableStateOf("") }
  var saving by remember { mutableStateOf<String?>(null) }
  var failed by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  val motion = LocalMotion.current
  val byKey = items.associateBy { it.key }
  // An exception for something the person no longer has (an app deleted) is not shown.
  val exceptions = given.levels.keys.filter { it in byKey }
  val rest = items.filter { it.key !in given.levels }
  fun set(row: String, key: String?, level: String?) {
    if (saving != null) return
    saving = row
    failed = null
    scope.launch {
      val kept = onSet(key, level)
      saving = null
      if (!kept) failed = row
    }
  }
  Column(modifier.fillMaxWidth().animateContentSize(if (open) motion.open() else motion.close()).testTag("use-${kind.path}")) {
    // Folded: one line with the level of every other thing and how many exceptions there are.
    val summary = useSummary(kind, given.others, exceptions.size)
    Row(
      Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
        .pressTone(RoundedCornerShape(12.dp), role = Role.Button) { open = !open; if (!open) adding = false }
        .semantics { stateDescription = if (open) "expanded" else "collapsed" }
        .padding(horizontal = 4.dp)
        .testTag("use-${kind.path}-summary"),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(stringResource(useTitle(kind)), style = MaterialTheme.typography.bodyLarge)
      // The level and the count are what matter here, so they take a second line before anything is cut.
      Text(summary, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
      lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    AnimatedVisibility(open, enter = disclosureIn(), exit = disclosureOut()) {
      Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (items.isEmpty()) {
          Meta(stringResource(useNone(kind)), Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
        }
        UseRow(
          kind,
          title = stringResource(R.string.use_others),
          icon = null,
          level = given.others,
          saving = saving == OTHERS,
          failed = failed == OTHERS,
          tag = "use-${kind.path}-others",
          canFollow = false,
        ) { level -> if (level != null && level != given.others) set(OTHERS, null, level) }
        if (exceptions.isNotEmpty()) Meta(stringResource(R.string.use_exceptions_label), Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp))
        for (key in exceptions) {
          val item = byKey.getValue(key)
          UseRow(kind, item.title, item.icon, given.level(key), saving == key, failed == key, "use-${kind.path}-$key", canFollow = true) { level ->
            if (level != given.levels[key]) set(key, key, level)
          }
        }
        if (rest.isNotEmpty()) {
          if (adding) {
            SearchPicker(
              label = stringResource(useAdd(kind)),
              items = PickerSearch.filter(query, rest.map { PickerItem(it.key, it.title, it.line) }),
              chosen = null,
              chosenTitle = null,
              query = query,
              onQuery = { query = it },
              open = true,
              onOpen = { if (!it) { adding = false; query = "" } },
              onPick = { key ->
                adding = false
                query = ""
                set(key, key, kind.added(given.others))
              },
              modifier = Modifier.padding(top = 6.dp),
              tag = "use-${kind.path}-picker",
              trigger = false,
            )
          } else {
            MedraButton(
              onClick = { adding = true },
              label = stringResource(R.string.use_add),
              icon = "plus",
              variant = ButtonVariant.Ghost,
              size = ButtonSize.Sm,
              modifier = Modifier.padding(top = 4.dp).testTag("use-${kind.path}-add"),
            )
          }
        }
      }
    }
  }
}

/**
 * What an agent can use of one [kind], the one place every kind and every screen goes through (the agent's card, hiring):
 * a kind with levels (apps) is [UseList], with its level for every other app; a kind it has or not (skills, MCP servers)
 * is [HasList], a list of what it has (docs/DESIGN.md).
 */
@Composable
fun AgentUse(
  kind: UseKind,
  given: Given,
  items: List<UseItem>,
  onSet: suspend (key: String?, level: String?) -> Boolean,
  onEdit: (String) -> Unit,
  modifier: Modifier = Modifier,
  startOpen: Boolean = false,
) {
  if (kind.levelled) UseList(kind, given, items, onSet, modifier, startOpen)
  else HasList(kind, given, items, onSet, onEdit, modifier, startOpen)
}

/**
 * What an agent has of a [kind] it has or not (skills, MCP servers): folded, its name and how many ("Skills · 3"); open,
 * only what it has, each with edit ([onEdit] opens the skill or the server's page) and remove, and "Añadir" with a search
 * over the rest. A change goes through [onSet] (on gives one, a null level takes it back, off takes away one the agent has
 * because it has every other one); the row says it is saving, and what shows after is [given] as the server read it back.
 */
@Composable
fun HasList(
  kind: UseKind,
  given: Given,
  items: List<UseItem>,
  onSet: suspend (key: String?, level: String?) -> Boolean,
  onEdit: (String) -> Unit,
  modifier: Modifier = Modifier,
  startOpen: Boolean = false,
) {
  var open by remember { mutableStateOf(startOpen) }
  var adding by remember { mutableStateOf(false) }
  var query by remember { mutableStateOf("") }
  var saving by remember { mutableStateOf<String?>(null) }
  var failed by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  val motion = LocalMotion.current
  val colors = MaterialTheme.colorScheme
  // Something the person no longer has (a skill archived, a server removed) is not shown.
  val has = items.filter { given.has(it.key) }
  val rest = items.filter { !given.has(it.key) }
  fun set(key: String, level: String?) {
    if (saving != null) return
    saving = key
    failed = null
    scope.launch {
      val kept = onSet(key, level)
      saving = null
      if (!kept) failed = key
    }
  }
  Column(modifier.fillMaxWidth().animateContentSize(if (open) motion.open() else motion.close()).testTag("use-${kind.path}")) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
        .pressTone(RoundedCornerShape(12.dp), role = Role.Button) { open = !open; if (!open) adding = false }
        .semantics { stateDescription = if (open) "expanded" else "collapsed" }
        .padding(horizontal = 4.dp)
        .testTag("use-${kind.path}-summary"),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(stringResource(R.string.use_count, stringResource(useTitle(kind)), has.size), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
      lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
    }
    AnimatedVisibility(open, enter = disclosureIn(), exit = disclosureOut()) {
      Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (has.isEmpty()) Meta(stringResource(useNoneHad(kind)), Modifier.padding(horizontal = 4.dp, vertical = 8.dp).testTag("use-${kind.path}-none"))
        for (item in has) {
          val edit = stringResource(R.string.use_edit, item.title)
          val remove = stringResource(R.string.use_remove, item.title)
          Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp).testTag("use-${kind.path}-${item.key}"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              item.icon?.let { name -> lucide(name)?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) } }
              FadingText(item.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
              if (saving == item.key) StatusText(stringResource(R.string.agent_level_saving), working = true, style = MaterialTheme.typography.labelMedium)
              MedraButton(onClick = { onEdit(item.key) }, icon = "pencil", description = edit, variant = ButtonVariant.Ghost, size = ButtonSize.Icon, modifier = Modifier.testTag("use-${kind.path}-${item.key}-edit"))
              MedraButton(
                onClick = { set(item.key, if (given.others == "on") "off" else null) },
                icon = "x",
                description = remove,
                variant = ButtonVariant.Ghost,
                size = ButtonSize.Icon,
                enabled = saving == null,
                modifier = Modifier.testTag("use-${kind.path}-${item.key}-remove"),
              )
            }
            if (failed == item.key) StatusText(stringResource(R.string.agent_level_failed), error = true, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
          }
        }
        // One that was added and not kept says so, although it is not in the list.
        failed?.takeIf { key -> has.none { it.key == key } }?.let {
          StatusText(stringResource(R.string.agent_level_failed), error = true, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
        }
        if (rest.isNotEmpty()) {
          if (adding) {
            SearchPicker(
              label = stringResource(useAdd(kind)),
              items = PickerSearch.filter(query, rest.map { PickerItem(it.key, it.title, it.line) }),
              chosen = null,
              chosenTitle = null,
              query = query,
              onQuery = { query = it },
              open = true,
              onOpen = { if (!it) { adding = false; query = "" } },
              onPick = { key ->
                adding = false
                query = ""
                set(key, "on")
              },
              modifier = Modifier.padding(top = 6.dp),
              tag = "use-${kind.path}-picker",
              trigger = false,
            )
          } else {
            MedraButton(
              onClick = { adding = true },
              label = stringResource(R.string.use_add),
              icon = "plus",
              variant = ButtonVariant.Ghost,
              size = ButtonSize.Sm,
              modifier = Modifier.padding(top = 4.dp).testTag("use-${kind.path}-add"),
            )
          }
        }
      }
    }
  }
}

private fun useNoneHad(kind: UseKind): Int =
  when (kind) {
    UseKind.Apps -> R.string.agent_apps_none
    UseKind.Skills -> R.string.use_skills_none_had
    UseKind.Connections -> R.string.use_connections_none_had
  }

/** One row: the thing, and its level in sight as a pill that opens the levels in place, one tap away. */
@Composable
private fun UseRow(kind: UseKind, title: String, icon: String?, level: String, saving: Boolean, failed: Boolean, tag: String, canFollow: Boolean, onChoose: (String?) -> Unit) {
  val colors = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      icon?.let { name -> lucide(name)?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) } }
      FadingText(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
      if (saving) StatusText(stringResource(R.string.agent_level_saving), working = true, style = MaterialTheme.typography.labelMedium)
      LevelMenu(kind, title, level, canFollow, tag, onChoose)
    }
    if (failed) StatusText(stringResource(R.string.agent_level_failed), error = true, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
  }
}

/** The level as a pill with a chevron; tapped, it grows into the kind's levels, the chosen one checked, and "Como las demás" for an exception. */
@Composable
private fun LevelMenu(kind: UseKind, title: String, level: String, canFollow: Boolean, tag: String, onChoose: (String?) -> Unit) {
  ChoicePill(
    title,
    kind.levels.map { it to useLevel(kind, it) },
    level,
    follow = if (canFollow) stringResource(R.string.use_follow) else null,
    quiet = level == kind.levels.first(),
    tag = tag,
    onChoose = onChoose,
  )
}

/**
 * A choice in sight as a pill with a chevron, the one every list of an agent's things uses: tapped, it grows into its
 * [options] (key and words), [chosen] checked, and [follow] (when given) to take the person's choice back.
 */
@Composable
internal fun ChoicePill(title: String, options: List<Pair<String, String>>, chosen: String, follow: String?, quiet: Boolean, tag: String, onChoose: (String?) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val words = options.firstOrNull { it.first == chosen }?.second ?: chosen
  val items = options.map { (key, said) -> MenuItem(said, if (key == chosen) "check" else "", tag = "$tag-option-$key") { onChoose(key) } } +
    if (follow != null) listOf(MenuItem(follow, "undo-2", tag = "$tag-follow") { onChoose(null) }) else emptyList()
  PopoverMenu(
    label = stringResource(R.string.use_level_of, title, words),
    items = items,
    modifier = Modifier.testTag(tag),
    align = PopoverAlign.End,
    width = 240.dp,
    triggerModifier = Modifier.height(36.dp).background(colors.surfaceContainer, CircleShape).padding(start = 14.dp, end = 10.dp),
    triggerShape = CircleShape,
  ) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(words, style = MaterialTheme.typography.labelLarge, color = if (quiet) colors.onSurfaceVariant else colors.onSurface)
      lucide("chevron-down")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant) }
    }
  }
}

/** How many of [tools] get each answer, in the order the answers show, leaving out the ones none gets. */
fun toolCounts(tools: List<AgentTool>): List<Pair<String, Int>> =
  TOOL_PERMISSIONS.map { p -> p to tools.count { it.permission == p } }.filter { it.second > 0 }

/** The words for Siempre, Preguntar and Nunca, the same wherever a phone action's answer shows. */
@Composable
fun toolPermission(permission: String): String =
  stringResource(
    when (permission) {
      "allow" -> R.string.tool_allow
      "deny" -> R.string.tool_deny
      else -> R.string.tool_ask
    },
  )

/**
 * The phone actions an agent has, each with Siempre, Preguntar or Nunca (docs/DESIGN.md, a list of what an agent has).
 * Folded, its name and how many get each answer ("Siempre 1 · Preguntar 10"); open, each action with its answer in
 * sight as a pill, one tap from the three and, once the person chose one, "Como diga su autonomía", which gives it back.
 * A change goes through [onSet]: the row says it is saving, and what shows after is [tools] as the server read them back,
 * or a line that says it was not kept.
 */
@Composable
fun ToolList(tools: List<AgentTool>, onSet: suspend (tool: String, permission: String?) -> Boolean, modifier: Modifier = Modifier, startOpen: Boolean = false) {
  var open by remember { mutableStateOf(startOpen) }
  var saving by remember { mutableStateOf<String?>(null) }
  var failed by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  val motion = LocalMotion.current
  val colors = MaterialTheme.colorScheme
  val options = TOOL_PERMISSIONS.map { it to toolPermission(it) }
  Column(modifier.fillMaxWidth().animateContentSize(if (open) motion.open() else motion.close()).testTag("use-tools")) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
        .pressTone(RoundedCornerShape(12.dp), role = Role.Button) { open = !open }
        .semantics { stateDescription = if (open) "expanded" else "collapsed" }
        .padding(horizontal = 4.dp)
        .testTag("use-tools-summary"),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(stringResource(R.string.tools_title), style = MaterialTheme.typography.bodyLarge)
      Text(toolCounts(tools).map { (p, n) -> "${toolPermission(p)} $n" }.joinToString(" · "), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 2)
      lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
    }
    AnimatedVisibility(open, enter = disclosureIn(), exit = disclosureOut()) {
      Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (tools.isEmpty()) Meta(stringResource(R.string.tools_none), Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
        for (tool in tools) {
          Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp).testTag("use-tools-${tool.tool}"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              lucide(dev.medra.app.ui.chat.toolIcon(tool.tool))?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
              FadingText(tool.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
              if (saving == tool.tool) StatusText(stringResource(R.string.agent_level_saving), working = true, style = MaterialTheme.typography.labelMedium)
              ChoicePill(
                tool.title,
                options,
                tool.permission,
                follow = if (tool.chosen) stringResource(R.string.tools_follow) else null,
                quiet = tool.permission == "ask",
                tag = "use-tools-${tool.tool}-pill",
              ) { permission ->
                if (saving == null && (permission != tool.permission || !tool.chosen) && (permission != null || tool.chosen)) {
                  saving = tool.tool
                  failed = null
                  scope.launch {
                    val kept = onSet(tool.tool, permission)
                    saving = null
                    if (!kept) failed = tool.tool
                  }
                }
              }
            }
            if (failed == tool.tool) StatusText(stringResource(R.string.agent_level_failed), error = true, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
          }
        }
      }
    }
  }
}

/** The name of the section for each kind. */
fun useTitle(kind: UseKind): Int =
  when (kind) {
    UseKind.Apps -> R.string.agent_access_label
    UseKind.Skills -> R.string.skills_title
    UseKind.Connections -> R.string.connections
  }

private fun useNone(kind: UseKind): Int =
  when (kind) {
    UseKind.Apps -> R.string.agent_apps_none
    UseKind.Skills -> R.string.use_skills_none
    UseKind.Connections -> R.string.use_connections_none
  }

private fun useAdd(kind: UseKind): Int =
  when (kind) {
    UseKind.Apps -> R.string.use_add_app
    UseKind.Skills -> R.string.use_add_skill
    UseKind.Connections -> R.string.use_add_connection
  }

/** The words for a level of [kind], the same everywhere it is shown. */
@Composable
fun useLevel(kind: UseKind, level: String): String =
  when (kind) {
    UseKind.Apps -> when (level) {
      "read" -> stringResource(R.string.agent_level_read)
      "change" -> stringResource(R.string.agent_level_change)
      else -> stringResource(R.string.agent_level_none)
    }
    UseKind.Skills, UseKind.Connections -> stringResource(if (level == "on") R.string.use_on else R.string.use_off)
  }

/** "Leer · 2 excepciones", or only the level when there are none. */
@Composable
fun useSummary(kind: UseKind, others: String, exceptions: Int): String =
  if (exceptions == 0) useLevel(kind, others)
  else stringResource(R.string.use_summary, useLevel(kind, others), pluralStringResource(R.plurals.use_exceptions, exceptions, exceptions))
