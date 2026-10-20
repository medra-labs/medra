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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.medra.app.R
import dev.medra.app.data.Agent
import dev.medra.app.settings.AvatarState
import dev.medra.app.ui.actions.AskHostScope
import dev.medra.app.ui.agents.AgentAvatar
import dev.medra.app.ui.chat.ChatThread
import dev.medra.app.ui.chat.ChatTurn
import dev.medra.app.ui.chat.ChatViewModel
import dev.medra.app.ui.chat.Composer
import dev.medra.app.ui.chat.QuestionPermission
import dev.medra.app.ui.chat.QueuedLines
import dev.medra.app.ui.chat.Refill
import dev.medra.app.ui.chat.ThreadFollow
import dev.medra.app.ui.chat.TurnView
import dev.medra.app.ui.chat.chatAvatarState
import dev.medra.app.ui.components.LocalMedraApps
import dev.medra.app.ui.motion.LocalToasts
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide

/**
 * Inside an app, the face in its top bar is Medra's own, not an agent of the app's (docs/DECISIONS.md, no agent in
 * between inside an app). It opens an ordinary Medra conversation over the bottom of the app, with the app in context:
 * the server tells Medra about the app on every turn of a conversation opened from it (services/src/medra/apps/context.py),
 * keeps it in Conversaciones marked with the app, and the app takes it up again the next time it opens.
 */

/** What Medra is doing in the app's conversation, as its face in the bar shows it. */
fun appMedraState(turns: List<ChatTurn>, face: Agent): AvatarState = chatAvatarState(turns.lastOrNull(), face.paused)

/** The small button in the app's top bar that opens Medra with the app in context: Medra's face, in what it is doing. */
@Composable
fun AppMedraButton(face: Agent, state: AvatarState, onClick: () -> Unit) {
  val label = stringResource(R.string.app_medra_open)
  Box(Modifier.size(40.dp).pressTone(CircleShape, onClick = onClick).semantics { contentDescription = label; role = Role.Button }, contentAlignment = Alignment.Center) {
    AgentAvatar(face.id, face.icon, state, 28.dp)
  }
}

/**
 * A panel over the bottom of the app, on the raised tone with a hairline, that leaves the app in sight above it. Medra's
 * conversation and the answer about agents' changes both sit in one.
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
 * Medra with the app in context ("Medra · Agua"), over the bottom of the app. The thread is the conversation's own,
 * drawn as in any conversation: its questions, plans, cards and steps, and steering while it works. It keeps to
 * [heightShare] of the screen so the app's figures stay in sight and change while it answers. [changed] is told when a
 * turn ends, so the page reads the app again.
 */
@Composable
fun AppMedraSheet(
  chat: ChatViewModel,
  appName: String,
  onNew: () -> Unit,
  onClose: () -> Unit,
  changed: () -> Unit,
  modifier: Modifier = Modifier,
  heightShare: Float = LocalAppsSettings.current.medraSheetShare,
) {
  val colors = MaterialTheme.colorScheme
  val context = LocalContext.current
  val toasts = LocalToasts.current
  val turns by chat.turns.collectAsStateWithLifecycle()
  val face by chat.agent.collectAsStateWithLifecycle()
  val myApps by chat.myApps.collectAsStateWithLifecycle()
  val height = LocalConfiguration.current.screenHeightDp.dp * heightShare
  val working = turns.any { it.working }
  // A turn that ends may have logged or changed the app: the page reads it again.
  LaunchedEffect(working) { if (!working && turns.isNotEmpty()) changed() }
  QuestionPermission(asking = turns.any { it.asking != null || it.exchanges.any { e -> e.pending } })
  BottomPanel(modifier, maxHeight = height) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      AgentAvatar(face.id, face.icon, appMedraState(turns, face), 32.dp)
      Text(stringResource(R.string.app_medra_title, face.name, appName), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
      if (turns.isNotEmpty()) RoundIcon("square-pen", stringResource(R.string.app_medra_new), onNew)
      RoundIcon("x", stringResource(R.string.close), onClose)
    }
    if (turns.isEmpty()) Text(stringResource(R.string.app_medra_hint, appName), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    val list = rememberLazyListState()
    val follow = remember { ThreadFollow() }
    CompositionLocalProvider(LocalMedraApps provides myApps) {
      AskHostScope(Modifier.weight(1f, fill = false)) {
        ChatThread(turns, list, Modifier, follow) { i, turn ->
          TurnView(
            turn,
            canRetry = i == turns.lastIndex,
            onSay = { if (chat.interact(i, it)) follow.on = true },
            onTap = { chat.tap(i, it) },
            onAnswer = { chat.answer(i, it) },
            onCard = { id, answer -> chat.answerCard(i, id, answer) },
            onOffer = { id, make -> chat.decideOffer(i, id, make) },
            onRetry = chat::retry,
            onPress = { group, label, act -> chat.press(i, group, label, act) },
            onSteer = if (i == turns.lastIndex) { line -> chat.queue(line) } else null,
          )
        }
      }
    }
    // Written while Medra works, a line waits above the bar until it reads it, as in the chat (docs/DECISIONS.md, "Writing while agents work").
    val queued by chat.queued.collectAsStateWithLifecycle()
    var refill by remember { mutableStateOf<Refill?>(null) }
    QueuedLines(queued, onEdit = { chat.pullBack(back = { refill = Refill(System.nanoTime(), it) }, read = { toasts?.show(context.getString(R.string.queued_already_read)) }) })
    Composer(
      working = working,
      onSend = chat::say,
      onStop = chat::stop,
      hint = stringResource(if (working) R.string.ask_while_working else R.string.ask),
      refill = refill,
    )
  }
}

/** One of the answers for agents' changes to an app's data, with what it means. */
data class AccessChoice(val permission: String, val label: Int, val means: Int)

/** The two answers, in the order the panel lists them. Which agents reach the app at all is set per agent. */
val ACCESS_CHOICES = listOf(
  AccessChoice("ask", R.string.app_access_ask, R.string.app_access_ask_means),
  AccessChoice("allow", R.string.app_access_allow, R.string.app_access_allow_means),
)

/**
 * What an agent that reaches this app may do with its data, opened from the app's "…" menu: change it freely, or ask
 * before each change (reading is free either way). The chosen one is in the chosen tone; under them, a line says where
 * the agents that reach the app are chosen.
 */
@Composable
fun AgentAccessPanel(access: String, onAccess: (String) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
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
    Text(stringResource(R.string.app_access_who), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
  }
}
