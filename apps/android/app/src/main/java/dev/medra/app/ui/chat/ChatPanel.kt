package dev.medra.app.ui.chat

import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.components.FadingLines
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.medra.app.R
import dev.medra.app.ui.actions.AskHostScope
import dev.medra.app.ui.agents.AgentAvatar
import dev.medra.app.ui.apps.BottomPanel
import dev.medra.app.ui.apps.RoundIcon
import dev.medra.app.ui.components.LocalMedraApps
import dev.medra.app.ui.motion.LocalToasts

/**
 * A conversation in a compact panel over the bottom of what is open, as the chats inside apps are: the agent's face and a
 * [title], the thread drawn as in any conversation (its words, screens, cards and steps, streaming in as they come), and
 * the field with the microphone. It keeps to [maxHeight] so what is behind stays in sight. [onExpand] opens the same
 * conversation full screen; [onNew] starts another; [quote] is said before what the person writes, as Ask Medra quotes a
 * selection, until the first message goes. [changed] hears each turn end. One panel serves the chat inside an app
 * ([dev.medra.app.ui.apps.AppMedraSheet]) and the chat that holding Home opens over any screen.
 */
@Composable
fun ChatPanel(
  chat: ChatViewModel,
  title: String,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
  maxHeight: Dp = Dp.Unspecified,
  hint: String? = null,
  onNew: (() -> Unit)? = null,
  onExpand: (() -> Unit)? = null,
  quote: String? = null,
  quoteFormat: String = "%1\$s\n\n%2\$s",
  writeAtStart: Boolean = false,
  changed: (() -> Unit)? = null,
) {
  val colors = MaterialTheme.colorScheme
  val context = LocalContext.current
  val toasts = LocalToasts.current
  val turns by chat.turns.collectAsStateWithLifecycle()
  val face by chat.agent.collectAsStateWithLifecycle()
  val myApps by chat.myApps.collectAsStateWithLifecycle()
  val working = turns.any { it.working }
  // A turn that ends may have changed something behind the panel: it is told, so it reads it again.
  LaunchedEffect(working) { if (!working && turns.isNotEmpty()) changed?.invoke() }
  QuestionPermission(asking = turns.any { it.asking != null || it.exchanges.any { e -> e.pending } })
  BottomPanel(modifier.testTag("chat-panel"), maxHeight = maxHeight) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      AgentAvatar(face.id, face.icon, chatAvatarState(turns.lastOrNull(), face.paused), 32.dp)
      FadingText(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
      if (onNew != null && turns.isNotEmpty()) RoundIcon("square-pen", stringResource(R.string.app_medra_new), onNew)
      // The same conversation, full screen; a message on its way waits until the server has named the conversation.
      if (onExpand != null && (turns.isEmpty() || chat.conversation != null)) RoundIcon("maximize-2", stringResource(R.string.chat_expand), onExpand)
      RoundIcon("x", stringResource(R.string.close), onClose)
    }
    if (turns.isEmpty() && hint != null) Text(hint, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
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
    // The selection this conversation was opened with, quoted above the field until the first message carries it.
    val quoted = quote?.takeIf { turns.isEmpty() && it.isNotBlank() }
    if (quoted != null) {
      Row(Modifier.height(IntrinsicSize.Min).padding(horizontal = 4.dp)) {
        Box(Modifier.width(2.dp).fillMaxHeight().background(colors.outlineVariant))
        FadingLines(quoted, 2, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
      }
    }
    // Written while Medra works, a line waits above the bar until it reads it, as in the chat (docs/DECISIONS.md, "Writing while agents work").
    val queued by chat.queued.collectAsStateWithLifecycle()
    var refill by remember { mutableStateOf<Refill?>(null) }
    QueuedLines(queued, onEdit = { chat.pullBack(back = { refill = Refill(System.nanoTime(), it) }, read = { toasts?.show(context.getString(R.string.queued_already_read)) }) })
    Composer(
      working = working,
      onSend = { said -> chat.say(if (quoted != null) quoteFormat.format(quoted.trim(), said.trim()) else said) },
      onStop = chat::stop,
      hint = stringResource(if (working) R.string.ask_while_working else R.string.ask),
      refill = refill,
      writeAtStart = writeAtStart,
    )
  }
}
