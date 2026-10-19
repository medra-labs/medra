package dev.medra.app.ui.home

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import dev.medra.app.data.Wake
import dev.medra.app.ui.agents.outcomeText
import dev.medra.app.ui.agents.whenText
import dev.medra.app.ui.render.Meta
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
  val onConversation: (String) -> Unit = {},
  val onOpen: (AppEntry) -> Unit = {},
  /** A routine's result on the "while you were away" block: its conversation opens. */
  val onWake: (Wake) -> Unit = {},
  /** The header of that block: the log of every wake. */
  val onWakeLog: () -> Unit = {},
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

/** The words a conversation starts with, up to [words] of them, for the Recent block. */
fun firstWords(conversation: Conversation, words: Int): String {
  val said = conversation.turns.firstOrNull()?.said?.takeIf { it.isNotBlank() } ?: conversation.title
  val parts = said.trim().split(Regex("\\s+"))
  return if (parts.size <= words) parts.joinToString(" ") else parts.take(words.coerceAtLeast(1)).joinToString(" ") + "…"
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
      AskTray(Modifier.sharedAskBar().askBarOrigin(26.dp), onClick = if (editing) null else actions.onAsk)
    }
    // The card fills its block: it scrolls in the room it has, with its actions beside it, so no part of the block is left empty.
    BlockKind.DayCard -> Box(Modifier.fillMaxSize().padding(horizontal = 4.dp).clip(RoundedCornerShape(20.dp))) {
      dayCard?.invoke(Modifier.fillMaxSize(), glass)
    }
    BlockKind.Agents -> AgentsBlock(feed.agents, editing, actions)
    BlockKind.Recent -> RecentBlock(feed.recent, editing, recentWords, actions)
    BlockKind.MedraApps -> MedraAppsBlock(minis, editing, look, iconSize, actions)
    BlockKind.Away -> AwayBlock(feed.away, editing, actions)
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

/** The latest conversations: the agent's avatar and the first words of each. A tap opens it. */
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
        Modifier.fillMaxWidth().heightIn(min = 26.dp).clip(RoundedCornerShape(13.dp)).pressTone(RoundedCornerShape(13.dp), enabled = !editing, role = Role.Button) { actions.onConversation(c.id) }
          .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        AgentAvatar(c.agentId, c.icon, AvatarState.Idle, LocalAvatarSettings.current.lineDp.dp)
        FadingText(firstWords(c, words), Modifier.weight(1f), MaterialTheme.typography.bodyMedium)
      }
    }
  }
  }
}

/**
 * What routines did while the person was away, one card per routine: its agent's avatar, which shows that it waits for the
 * person when it does (the avatar is the state, with no badge), the routine's name and when, and what it did or what it
 * waits for. A tap opens the routine's conversation; the header opens the log of every wake.
 */
@Composable
private fun AwayBlock(away: List<Wake>, editing: Boolean, actions: BlockActions) {
  val colors = MaterialTheme.colorScheme
  BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 4.dp)) {
    // As many cards as the block has room for under its header, never half a card.
    val fit = ((maxHeight - 34.dp) / 50.dp).toInt().coerceAtLeast(1)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      BlockHeader("history", stringResource(R.string.block_away), !editing, actions.onWakeLog)
      if (away.isEmpty()) {
        Text(stringResource(R.string.block_away_none), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      }
      away.take(fit).forEach { wake ->
        val who = wake.agentName ?: wake.agent
        val label = stringResource(R.string.block_away_open, who)
        Row(
          Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainer)
            .pressTone(RoundedCornerShape(16.dp), enabled = !editing, role = Role.Button) { actions.onWake(wake) }
            .semantics(mergeDescendants = true) { contentDescription = label }
            .padding(horizontal = 10.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          val state = when (wake.outcome) {
            "waiting" -> AvatarState.Waiting
            "running" -> AvatarState.Working
            "error", "interrupted" -> AvatarState.Blocked
            else -> AvatarState.Done
          }
          AgentAvatar(wake.agent, wake.agentIcon, state, LocalAvatarSettings.current.lineDp.dp + 4.dp)
          Column(Modifier.weight(1f)) {
            Meta(listOf(wake.name.ifBlank { who }, whenText(wake.at)).joinToString(" · "))
            // What waits for the person takes the colour of what needs care, and says what it asks.
            FadingText(
              outcomeText(wake),
              style = MaterialTheme.typography.bodyMedium,
              color = if (wake.waiting) toneColor(Tone.Warn) else colors.onSurface,
            )
          }
        }
      }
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
