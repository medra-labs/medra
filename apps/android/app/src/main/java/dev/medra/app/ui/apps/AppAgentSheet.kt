package dev.medra.app.ui.apps

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.settings.AvatarState
import dev.medra.app.ui.actions.StatusText
import dev.medra.app.ui.agents.AgentAvatar
import dev.medra.app.ui.chat.Composer
import dev.medra.app.ui.chat.ScreenIn
import dev.medra.app.ui.chat.SentBubble
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.Stagger
import dev.medra.app.ui.motion.WordsIn
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide

/** What the app's agent is doing, as its avatar shows it. */
fun avatarStateOf(state: AppAgentState): AvatarState = when {
  state.failed || state.exchanges.lastOrNull()?.failed == true -> AvatarState.Blocked
  state.working && state.exchanges.lastOrNull()?.text.isNullOrEmpty() -> AvatarState.Thinking
  state.working -> AvatarState.Working
  else -> AvatarState.Idle
}

/** The small button in the app's top bar that opens its agent: the agent's own avatar, which shows what it is doing. */
@Composable
fun AppAgentButton(app: String, icon: String, state: AvatarState, onClick: () -> Unit) {
  val label = stringResource(R.string.app_agent_ask)
  Box(Modifier.size(40.dp).pressTone(CircleShape, onClick = onClick).semantics { contentDescription = label; role = Role.Button }, contentAlignment = Alignment.Center) {
    AgentAvatar("app-$app", icon, state, 28.dp)
  }
}

/**
 * A panel over the bottom of the app, on the raised tone with a hairline, that leaves the app in sight above it. The app's
 * agent and the answer about agents and its data both sit in one.
 */
@Composable
private fun BottomPanel(modifier: Modifier = Modifier, maxHeight: Dp = Dp.Unspecified, content: @Composable ColumnScope.() -> Unit) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
  Column(
    modifier.fillMaxWidth().heightIn(max = maxHeight).background(colors.surfaceContainerHigh, shape)
      .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), shape).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) { content() }
}

@Composable
private fun RoundIcon(icon: String, label: String, onClick: () -> Unit) {
  Box(Modifier.size(40.dp).pressTone(CircleShape, onClick = onClick).semantics { contentDescription = label; role = Role.Button }, contentAlignment = Alignment.Center) {
    lucide(icon)?.let { Icon(it, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}

/**
 * "Ask this app": a compact conversation with the app's own agent, over the app. Its header is the agent (the app's
 * avatar and "Agent of <app>"), a new conversation and close; the thread is the person's bubbles and the agent's plain
 * words, with a shimmering status line while it works; the bar is the chat's own. The thread keeps to [heightShare] of
 * the screen so the app's figures stay in sight and change while it answers.
 */
@Composable
fun AppAgentSheet(
  state: AppAgentState,
  app: String,
  name: String,
  icon: String,
  onSend: (String) -> Boolean,
  onNew: () -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
  heightShare: Float = LocalAppsSettings.current.agentSheetShare,
) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val height = LocalConfiguration.current.screenHeightDp.dp * heightShare
  BottomPanel(modifier, maxHeight = height) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      AgentAvatar("app-$app", icon, avatarStateOf(state), 32.dp)
      Text(stringResource(R.string.app_agent_of, name), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
      if (state.shown.isNotEmpty()) RoundIcon("square-pen", stringResource(R.string.app_agent_new), onNew)
      RoundIcon("x", stringResource(R.string.close), onClose)
    }
    val scroll = rememberScrollState()
    val shown = state.shown
    LaunchedEffect(shown.size, shown.lastOrNull()?.text?.length) { scroll.animateScrollTo(scroll.maxValue) }
    Column(Modifier.weight(1f, fill = false).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      if (shown.isEmpty()) Text(stringResource(R.string.app_agent_hint, name), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      shown.forEachIndexed { i, ex ->
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { SentBubble(ex.said) }
        val arriving = remember { !ex.done }
        if (ex.words.isNotEmpty()) WordsIn(ex.words, MaterialTheme.typography.bodyLarge, animate = arriving)
        state.screens[i]?.piece?.let { piece -> ScreenIn(piece, arriving, remember { Stagger(motion.staggerMillis) }) }
        if (!ex.done && ex.words.isEmpty()) StatusText(ex.status ?: stringResource(R.string.app_agent_thinking), working = true, style = MaterialTheme.typography.labelMedium)
        if (ex.failed) StatusText(stringResource(R.string.app_agent_failed), error = true, style = MaterialTheme.typography.labelMedium)
      }
      if (state.failed) StatusText(stringResource(R.string.app_agent_failed), error = true, style = MaterialTheme.typography.labelMedium)
    }
    Composer(working = state.working, onSend = onSend, onStop = {})
  }
}

/** One of the answers for agents and an app's data, with what it means. */
data class AccessChoice(val permission: String, val label: Int, val means: Int)

/** The three answers, in the order the panel lists them. */
val ACCESS_CHOICES = listOf(
  AccessChoice("allow", R.string.app_access_allow, R.string.app_access_allow_means),
  AccessChoice("ask", R.string.app_access_ask, R.string.app_access_ask_means),
  AccessChoice("deny", R.string.app_access_deny, R.string.app_access_deny_means),
)

/**
 * Whether Medra's agents may read or write this app's data, opened from the app's "…" menu: allow, ask each time or
 * never, the chosen one in the chosen tone. Under it, whether the app has its own agent, which is part of the app and
 * is not asked. [agentOn] is null for an app that cannot have one (a live app).
 */
@Composable
fun AgentAccessPanel(access: String, agentOn: Boolean?, onAccess: (String) -> Unit, onAgent: (Boolean) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  BottomPanel(modifier) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(R.string.app_access_title), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
      RoundIcon("x", stringResource(R.string.close), onClose)
    }
    Column(Modifier.fillMaxWidth().background(colors.onSurface.copy(alpha = 0.06f), RoundedCornerShape(16.dp)).padding(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      for (choice in ACCESS_CHOICES) {
        val chosen = choice.permission == access
        val shape = RoundedCornerShape(12.dp)
        Column(
          Modifier.fillMaxWidth().background(if (chosen) colors.onSurface.copy(alpha = 0.12f) else Color.Transparent, shape)
            .pressTone(shape) { onAccess(choice.permission) }.semantics { selected = chosen; role = Role.RadioButton }.padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
          Text(stringResource(choice.label), style = MaterialTheme.typography.bodyLarge)
          Text(stringResource(choice.means), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
      }
    }
    if (agentOn != null) {
      Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
          Text(stringResource(R.string.app_agent_switch), style = MaterialTheme.typography.bodyLarge)
          Text(stringResource(R.string.app_agent_switch_means), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Switch(agentOn, onCheckedChange = onAgent)
      }
    }
  }
}
