package dev.medra.app.ui.home

import dev.medra.app.data.shownTitle
import dev.medra.app.ui.motion.SoftText

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import dev.medra.app.ui.components.FadingLines
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.Agent
import dev.medra.app.data.AppEntry
import dev.medra.app.data.Conversation
import dev.medra.app.data.AwayEntry
import dev.medra.app.ui.agents.whenText
import dev.medra.app.ui.render.toneColor
import dev.medra.app.contract.Tone
import dev.medra.app.ui.components.AskTray
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.motion.askBarOrigin
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.sharedAskBar
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.actions.Hint
import dev.medra.app.settings.AvatarState
import dev.medra.app.ui.agents.AgentAvatar
import dev.medra.app.ui.agents.LocalAvatarSettings
import dev.medra.app.ui.agents.avatarLineText

/** What Medra's blocks do when they are tapped. */
class BlockActions(
  val onAsk: () -> Unit = {},
  val onAgents: () -> Unit = {},
  val onAgent: (String) -> Unit = {},
  val onConversations: () -> Unit = {},
  /** A conversation of the Recent block: its id and its agent (for one only the server has). */
  val onConversation: (String, String) -> Unit = { _, _ -> },
  val onOpen: (AppEntry) -> Unit = {},
  /** An entry of the "while you were away" block: where it happened opens ([awayTarget]). */
  val onAway: (AwayEntry) -> Unit = {},
  /** Yes or no, in place, to the permission an entry waits on. True when the server took it. */
  val onAnswer: suspend (AwayEntry, Boolean) -> Boolean = { _, _ -> false },
  /** A failed routine, woken again. True when it started. */
  val onRetry: suspend (AwayEntry) -> Boolean = { false },
  /** Undoes a change an agent made by itself. True when the server took it. */
  val onUndo: suspend (AwayEntry) -> Boolean = { false },
  /** The entries the block has on screen, so leaving the home can count them as seen. */
  val onAwayShown: (List<String>) -> Unit = {},
  /** The header of that block: the log of every wake. */
  val onWakeLog: () -> Unit = {},
  /** The offer at the end of that block: what Medra can add, opened in its own screen. */
  val onOffer: (dev.medra.app.data.AddOffer) -> Unit = {},
  /** Not now to that offer. True when the server took it. */
  val onOfferDismiss: suspend (dev.medra.app.data.AddOffer) -> Boolean = { false },
)

/** The name a block goes by, in the Add sheet and for TalkBack. */
internal fun blockName(kind: BlockKind): Int = when (kind) {
  BlockKind.Greeting -> R.string.block_greeting
  BlockKind.Ask -> R.string.block_ask
  BlockKind.DayCard -> R.string.block_day_card
  BlockKind.Agents -> R.string.block_agents
  BlockKind.Recent -> R.string.block_recent
  BlockKind.MedraApps -> R.string.block_medra_apps
  BlockKind.Away -> R.string.block_away
}

internal fun blockIcon(kind: BlockKind): String = when (kind) {
  BlockKind.Greeting -> "sun"
  BlockKind.Ask -> "message-circle"
  BlockKind.DayCard -> "calendar"
  BlockKind.Agents -> "users"
  BlockKind.Recent -> "messages-square"
  BlockKind.MedraApps -> "layout-grid"
  BlockKind.Away -> "history"
}


/**
 * One of Medra's blocks, drawn to fill its cells. [editing] makes it inert (taps choose it instead), and the Ask bar does not
 * travel into a conversation from a page being edited.
 */
@Composable
internal fun BlockContent(
  kind: BlockKind,
  editing: Boolean,
  feed: HomeFeed,
  minis: List<AppEntry>,
  look: HomeLook,
  iconSize: androidx.compose.ui.unit.Dp,
  recentWords: Int,
  actions: BlockActions,
  dayCard: (@Composable (Modifier, PhotoGlass) -> Unit)?,
  glass: PhotoGlass = PhotoGlass(),
) {
  when (kind) {
    BlockKind.Greeting -> Box(Modifier.fillMaxSize().padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) { Greeting() }
    BlockKind.Ask -> Box(Modifier.fillMaxSize().padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
      // The conversation grows out of this box and folds back into it.
      AskTray(Modifier.sharedAskBar().askBarOrigin(26.dp), onClick = if (editing) null else actions.onAsk, glass = glass)
    }
    // The card fills its block: it scrolls in the room it has, with its actions beside it, so no part of the block is left empty.
    BlockKind.DayCard -> Box(Modifier.fillMaxSize().padding(horizontal = 4.dp).clip(RoundedCornerShape(20.dp))) {
      dayCard?.invoke(Modifier.fillMaxSize(), glass)
    }
    BlockKind.Agents -> AgentsBlock(feed.agents, editing, actions)
    BlockKind.Recent -> RecentBlock(feed.recent, editing, recentWords, actions)
    BlockKind.MedraApps -> MedraAppsBlock(minis, editing, look, iconSize, actions)
    BlockKind.Away -> AwayBlock(feed.away, editing, actions, feed.offer)
  }
}

/** The line at the top of a block that opens its whole list: an icon, a name and a chevron. */
@Composable
private fun BlockHeader(icon: String, title: String, enabled: Boolean, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    lucide(icon)?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
    Text(title, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
    lucide("chevron-right")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant) }
  }
}

/**
 * The person's agents as avatars that show what each one is doing. A tap opens a conversation with it; holding one says in a
 * line what it is doing.
 */
@Composable
private fun AgentsBlock(agents: List<Agent>?, editing: Boolean, actions: BlockActions) {
  val colors = MaterialTheme.colorScheme
  val avatars = LocalAvatarSettings.current
  BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 4.dp)) {
    val avatar = minOf(avatars.homeMaxDp.dp, maxHeight - 54.dp).coerceAtLeast(avatars.homeMinDp.dp)
    val slot = avatar + 22.dp
    val fit = (maxWidth / slot).toInt().coerceAtLeast(1)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      BlockHeader("users", stringResource(R.string.block_agents), !editing, actions.onAgents)
      val hired = agents.orEmpty().filter { it.hired }
      if (hired.isEmpty()) {
        Text(
          stringResource(if (agents == null) R.string.block_agents_unknown else R.string.block_agents_none),
          Modifier.padding(horizontal = 8.dp),
          style = MaterialTheme.typography.bodyMedium,
          color = colors.onSurfaceVariant,
        )
      } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          hired.take(fit).forEach { agent ->
            val label = stringResource(R.string.talk_to_agent, agent.name)
            Column(
              Modifier.width(slot).pressTone(RoundedCornerShape(16.dp), enabled = !editing, role = Role.Button) { actions.onAgent(agent.id) }
                .semantics(mergeDescendants = true) { contentDescription = label }.padding(vertical = 2.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
            ) {
              if (editing) AgentAvatar(agent, avatar)
              else Hint(avatarLineText(agent), Modifier.claimHold(LocalHoldClaim.current)) { AgentAvatar(agent, avatar) }
              FadingText(agent.name, Modifier.padding(top = 2.dp), MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
            }
          }
        }
      }
    }
  }
}

/** The latest conversations: the agent's avatar and the title of each (its first words until it has one). A tap opens it. */
@Composable
private fun RecentBlock(recent: List<Conversation>, editing: Boolean, words: Int, actions: BlockActions) {
  val colors = MaterialTheme.colorScheme
  BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 4.dp)) {
  // As many lines as the block has room for under its header, never half a line.
  val fit = ((maxHeight - 34.dp) / 30.dp).toInt().coerceAtLeast(1)
  Column(Modifier.fillMaxSize()) {
    BlockHeader("messages-square", stringResource(R.string.block_recent), !editing, actions.onConversations)
    if (recent.isEmpty()) {
      Text(stringResource(R.string.block_recent_none), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
    recent.take(fit).forEach { c ->
      Row(
        Modifier.fillMaxWidth().heightIn(min = 26.dp).clip(RoundedCornerShape(13.dp)).pressTone(RoundedCornerShape(13.dp), enabled = !editing, role = Role.Button) { actions.onConversation(c.id, c.agentId) }
          .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        AgentAvatar(c.agentId, c.icon, AvatarState.Idle, LocalAvatarSettings.current.lineDp.dp)
        SoftText(c.shownTitle(words), MaterialTheme.typography.bodyMedium, Modifier.weight(1f))
      }
    }
  }
  }
}

/**
 * What agents did in the background since the person last looked, in the server's order (what waits for their yes, what
 * failed, what was done, what is worth knowing). Each entry is its agent's avatar, which is the state with no badge, what it
 * was and when, and up to two lines. A permission is answered in place, and a failed routine can be woken again in place; a
 * tap opens where it happened. The block shows as many entries as fit whole ([FitColumn]); when some are left out, "N more"
 * at the end of the header opens them all in a sheet over the home, so the person's layout never changes by itself. The
 * header opens the log of every wake, where what was seen stays.
 */
@Composable
private fun AwayBlock(away: List<AwayEntry>, editing: Boolean, actions: BlockActions, offer: dev.medra.app.data.AddOffer? = null) {
  val colors = MaterialTheme.colorScheme
  var all by rememberSaveable { mutableStateOf(false) }
  Box(Modifier.fillMaxSize().padding(horizontal = 4.dp)) {
    if (away.isEmpty()) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BlockHeader("history", stringResource(R.string.block_away), !editing, actions.onWakeLog)
        // With nothing new, the offer takes the place of the line that says so.
        if (offer != null) OfferLine(offer, editing, actions)
        else Text(stringResource(R.string.block_away_none), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      }
      return@Box
    }
    // The offer goes last, after everything agents did, and is the first to give way when the block is short. However tall
    // the block, it lists at most ListSettings.shown entries; the rest are a tap away in the sheet.
    val listed = minOf(away.size, dev.medra.app.settings.LocalListSettings.current.shown)
    FitColumn(
      listed + (if (offer != null) 1 else 0),
      Modifier.fillMaxWidth(),
      head = { fit ->
        val left = fit?.let { away.size - minOf(it.shown, listed) } ?: 0
        if (fit != null) {
          val ids = away.take(minOf(fit.shown, listed)).map { it.id }
          LaunchedEffect(ids) { actions.onAwayShown(ids) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          BlockHeader("history", stringResource(R.string.block_away), !editing, actions.onWakeLog)
          Spacer(Modifier.weight(1f))
          // With none of them drawn (a block too short for even one), the link does not say "more" over an empty block.
          if (left > 0) MoreLink(left, enabled = !editing, none = fit?.shown == 0) { all = true }
        }
      },
    ) { i, compact -> if (i < listed) key(away[i].id) { AwayRow(away[i], editing, actions, compact) } else offer?.let { key(it.id) { OfferLine(it, editing, actions) } } }
  }
  HomeSheet(all && !editing, stringResource(R.string.block_away), onDismiss = { all = false }) {
    LaunchedEffect(away.map { it.id }) { actions.onAwayShown(away.map { it.id }) }
    val inSheet = BlockActions(onAway = { all = false; actions.onAway(it) }, onAnswer = actions.onAnswer, onRetry = actions.onRetry)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      away.forEach { entry -> key(entry.id) { AwayRow(entry, editing = false, actions = inSheet, compact = false, lines = Int.MAX_VALUE) } }
    }
  }
}

/**
 * One thing Medra can add, at the end of the "while you were away" block (docs/DECISIONS.md, "Learning through permissions,
 * on the phone"): a quiet row with no fill, that opens Añadir a Medra, and a cross for Not now, which the server keeps.
 */
@Composable
private fun OfferLine(offer: dev.medra.app.data.AddOffer, editing: Boolean, actions: BlockActions) {
  val colors = MaterialTheme.colorScheme
  val line = stringResource(R.string.offer_home_line, offer.title)
  val open = stringResource(R.string.offer_home_open, offer.title)
  Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(end = 2.dp).testTag("home-offer-${offer.id}"), verticalAlignment = Alignment.CenterVertically) {
    Row(
      Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(16.dp))
        .pressTone(RoundedCornerShape(16.dp), enabled = !editing, role = Role.Button) { actions.onOffer(offer) }
        .semantics(mergeDescendants = true) { contentDescription = open }
        .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Box(Modifier.size(LocalAvatarSettings.current.lineDp.dp + 4.dp), contentAlignment = Alignment.Center) {
        lucide(dev.medra.app.ui.learning.offerIcon(offer))?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
      }
      FadingLines(line, maxLines = 1, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
    if (!editing) AwayIcon("x", stringResource(R.string.offer_dismiss), stringResource(R.string.offer_failed)) { actions.onOfferDismiss(offer) }
  }
}

/** "N more" at the end of a block's header: it opens everything the block left out. */
@Composable
private fun MoreLink(left: Int, enabled: Boolean, none: Boolean = false, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val label = stringResource(if (none) R.string.list_see else R.string.rows_more, left)
  Row(
    Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), enabled = enabled, role = Role.Button, onClick = onClick)
      .clearAndSetSemantics { contentDescription = label; role = Role.Button }.padding(horizontal = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(stringResource(if (none) R.string.list_see else R.string.list_more, left), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
  }
}

/**
 * One entry: its agent's avatar, what it was and when, and its line in [lines] lines, one in the block (the sheet that
 * lists them all shows it whole), with what can be done in place.
 * [compact], for a block too short to hold the entry whole, leaves out the line of what and when (TalkBack still says it),
 * so the line keeps its two lines.
 */
@Composable
private fun AwayRow(entry: AwayEntry, editing: Boolean, actions: BlockActions, compact: Boolean, lines: Int = 1) {
  val colors = MaterialTheme.colorScheme
  val who = entry.agentName ?: entry.agent
  val meta = listOf(entry.title.ifBlank { who }, whenText(entry.at)).joinToString(" · ")
  val label = stringResource(R.string.away_open, meta)
  Row(
    Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainer)
      .padding(end = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(
      Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(16.dp))
        .pressTone(RoundedCornerShape(16.dp), enabled = !editing, role = Role.Button) { actions.onAway(entry) }
        .semantics(mergeDescendants = true) { contentDescription = label }
        .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      AgentAvatar(entry.agent, entry.agentIcon, awayAvatar(entry), LocalAvatarSettings.current.lineDp.dp + 4.dp)
      Column(Modifier.weight(1f)) {
        if (!compact) FadingText(meta, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        // What waits for the person takes the colour of what needs care, what failed the colour of what went wrong.
        FadingLines(entry.line, maxLines = lines, style = MaterialTheme.typography.bodyMedium, color = awayTone(entry)?.let { toneColor(it) } ?: colors.onSurface)
      }
    }
    if (!editing) {
      when (awayAction(entry)) {
        AwayAction.Answer -> Row(verticalAlignment = Alignment.CenterVertically) {
          AwayIcon("check", stringResource(if (entry.change != null) R.string.away_approve else R.string.away_allow), stringResource(R.string.away_too_late), solid = true) { actions.onAnswer(entry, true) }
          AwayIcon("x", stringResource(R.string.away_decline), stringResource(R.string.away_too_late)) { actions.onAnswer(entry, false) }
        }
        AwayAction.Undo -> AwayIcon("undo-2", stringResource(R.string.away_undo), stringResource(R.string.away_retry_failed)) { actions.onUndo(entry) }
        AwayAction.Retry -> AwayIcon("rotate-ccw", stringResource(R.string.away_retry), stringResource(R.string.away_retry_failed)) { actions.onRetry(entry) }
        AwayAction.None -> Unit
      }
    }
  }
}

/**
 * A small round action of an entry, the size of Medra's other icon actions, named for TalkBack. [solid] is the one that does
 * it, on the fill tone. While it works it stays pressed and takes no second tap; when the server did not take it, its name
 * becomes [failed] (it said why) and the icon the danger colour, until the block reads the entry again.
 */
@Composable
private fun AwayIcon(icon: String, label: String, failed: String, solid: Boolean = false, action: suspend () -> Boolean) {
  val colors = MaterialTheme.colorScheme
  val scope = rememberCoroutineScope()
  var busy by remember { mutableStateOf(false) }
  var refused by remember { mutableStateOf(false) }
  val name = if (refused) failed else label
  // The target is as big as the day card's actions; what shows of it is a small circle.
  Box(
    Modifier.size(40.dp).semantics { contentDescription = name }
      .pressTone(CircleShape, enabled = !busy, role = Role.Button) {
        busy = true
        scope.launch { refused = !action(); busy = false }
      }
      .alpha(if (busy) 0.5f else 1f),
    contentAlignment = Alignment.Center,
  ) {
    val tint = when {
      refused -> toneColor(Tone.Danger)
      solid -> colors.onPrimary
      else -> colors.onSurfaceVariant
    }
    Box(Modifier.size(28.dp).then(if (solid && !refused) Modifier.background(colors.primary, CircleShape) else Modifier), contentAlignment = Alignment.Center) {
      lucide(icon)?.let { Icon(it, null, Modifier.size(16.dp), tint = tint) }
    }
  }
}

/** The apps the person's agents made, as icons, as many as fit. */
@Composable
private fun MedraAppsBlock(minis: List<AppEntry>, editing: Boolean, look: HomeLook, iconSize: androidx.compose.ui.unit.Dp, actions: BlockActions) {
  val colors = MaterialTheme.colorScheme
  BoxWithConstraints(Modifier.fillMaxSize().padding(4.dp)) {
    if (minis.isEmpty()) {
      Text(stringResource(R.string.block_medra_apps_none), Modifier.align(Alignment.CenterStart).padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      return@BoxWithConstraints
    }
    val slotW = iconSize + 24.dp
    val slotH = iconSize + if (look.labels) 26.dp else 8.dp
    val cols = (maxWidth / slotW).toInt().coerceAtLeast(1)
    val rows = (maxHeight / slotH).toInt().coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      minis.take(cols * rows).chunked(cols).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
          row.forEach { app ->
            Column(
              // No clip: a rounded clip cut the first letter of a long name at the slot's corner. The press tone keeps its shape.
              Modifier.width(slotW).pressTone(RoundedCornerShape(16.dp), enabled = !editing, role = Role.Button) { actions.onOpen(app) }
                .semantics(mergeDescendants = true) { contentDescription = app.label }.padding(vertical = 2.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
            ) {
              AppIconImage(app, Modifier, iconSize, look.iconStyle, look.tint)
              if (look.labels) FadingText(app.label, Modifier.padding(top = 4.dp).padding(horizontal = 4.dp), MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
            }
          }
        }
      }
    }
  }
}
