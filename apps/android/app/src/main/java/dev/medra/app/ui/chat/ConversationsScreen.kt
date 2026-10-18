package dev.medra.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.contract.Thread
import dev.medra.app.data.Conversation
import dev.medra.app.data.ConversationStore
import dev.medra.app.ui.components.TwoAnswers
import dev.medra.app.ui.feedback.AnimatedList
import dev.medra.app.ui.feedback.EaseSoft
import dev.medra.app.ui.feedback.FirstLoad
import dev.medra.app.ui.feedback.LocalFeedbackMotion
import dev.medra.app.ui.feedback.Skeleton
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.render.ThreadRow
import dev.medra.app.ui.render.rich.EmptyState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The saved conversations, newest first, drawn with the same thread rows as the scenarios. A long press offers to delete one, in place. */
@Composable
fun ConversationsScreen(onOpen: (String) -> Unit, onNew: () -> Unit, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val store = remember { ConversationStore(context.applicationContext) }
  // Null until the first read ends: that is the only moment with nothing to show, so the only one with a skeleton.
  var conversations by remember { mutableStateOf<List<Conversation>?>(null) }
  var deleting by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(Unit) { conversations = withContext(Dispatchers.IO) { store.all() } }
  val motion = LocalMotion.current
  val look = LocalFeedbackMotion.current
  val scroll = rememberScrollState()
  Column(modifier.fillMaxSize().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Text(stringResource(R.string.conversations), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 24.dp))
    Text(stringResource(R.string.new_conversation), Modifier.background(MaterialTheme.colorScheme.primary, CircleShape).clickable(onClick = onNew).padding(horizontal = 18.dp, vertical = 11.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary)
    val saved = conversations
    // The list scrolls on its own, under the title and the button.
    Column(Modifier.weight(1f).scrollIndicator(scroll).verticalScroll(scroll)) {
      FirstLoad(loading = saved == null, placeholder = { ConversationsSkeleton() }) {
        val all = saved.orEmpty()
        // The agent's name is in the preview only when the conversations are with different agents.
        val several = all.map { it.agentId }.distinct().size > 1
        AnimatedList(
          all,
          key = { it.id },
          spacing = 4.dp,
          empty = {
            EmptyState(
              stringResource(R.string.no_conversations),
              icon = "messages-square",
              description = stringResource(R.string.no_conversations_hint),
            )
          },
        ) { c ->
          val row = Thread(title = c.title, text = c.turns.last().text.preview(), agent = if (several) c.agent else "", icon = c.icon, time = c.updated.label())
          Column {
            ThreadRow(row, onLongClick = { deleting = c.id }, onClick = { if (deleting == c.id) deleting = null else onOpen(c.id) })
            // Asking whether to delete appears in the row's own place: its room opens and the words come into focus.
            AnimatedVisibility(
              deleting == c.id,
              enter = expandVertically(tween(if (motion.reduced) 0 else motion.openMillis, easing = MedraEase)) + fadeIn(tween(if (motion.reduced) 0 else look.appearMillis, easing = EaseSoft)),
              exit = fadeOut(tween(if (motion.reduced) 0 else look.leaveMillis, easing = LinearEasing)) + shrinkVertically(tween(if (motion.reduced) 0 else motion.closeMillis, easing = MedraEase)),
            ) {
              Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(22.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.delete_conversation), style = MaterialTheme.typography.titleMedium)
                TwoAnswers(
                  stringResource(R.string.delete),
                  stringResource(R.string.keep),
                  {
                    deleting = null
                    conversations = conversations.orEmpty().filter { it.id != c.id }
                    store.delete(c.id)
                  },
                  { deleting = null },
                )
              }
            }
          }
        }
      }
    }
  }
}

/** The shape of a thread row, as the list will have it: a round face, a title line and a line of preview. */
@Composable
private fun ConversationsSkeleton() {
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    repeat(5) {
      Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Skeleton(Modifier.size(48.dp), circle = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Skeleton(Modifier.fillMaxWidth(0.45f).height(16.dp))
          Skeleton(Modifier.fillMaxWidth(0.85f).height(13.dp))
        }
      }
    }
  }
}

/** The words of an answer for a list row: the plain text, not the code of a screen. */
private fun String.preview(): String = dev.medra.app.data.ReplySplit.of(this).let { listOf(it.before, it.after).firstOrNull { s -> s.isNotBlank() } ?: "·" }.lineSequence().first().take(90)

private fun Long.label(): String {
  val at = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault())
  return if (at.toLocalDate() == LocalDate.now()) at.format(DateTimeFormatter.ofPattern("HH:mm")) else at.format(DateTimeFormatter.ofPattern("d MMM"))
}
