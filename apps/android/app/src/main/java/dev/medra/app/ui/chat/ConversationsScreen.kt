package dev.medra.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.contract.Thread
import dev.medra.app.contract.Piece.Threads
import dev.medra.app.data.Conversation
import dev.medra.app.data.ConversationStore
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.PieceView
import dev.medra.app.ui.render.ProvideGo
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The saved conversations, newest first, drawn with the same thread rows as the scenarios. */
@Composable
fun ConversationsScreen(onOpen: (String) -> Unit, onNew: () -> Unit, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val store = remember { ConversationStore(context.applicationContext) }
  val conversations by produceState<List<Conversation>>(emptyList()) { value = withContext(Dispatchers.IO) { store.all() } }
  Column(modifier.fillMaxSize().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Text(stringResource(R.string.conversations), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 24.dp))
    Text(stringResource(R.string.new_conversation), Modifier.background(MaterialTheme.colorScheme.primary, CircleShape).clickable(onClick = onNew).padding(horizontal = 18.dp, vertical = 11.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary)
    if (conversations.isEmpty()) Meta(stringResource(R.string.no_conversations))
    else {
      val rows = conversations.mapIndexed { i, c -> Thread(title = c.title, text = c.turns.last().text.preview(), agent = c.agent, icon = c.icon, time = c.updated.label(), to = i) }
      // The list scrolls on its own, under the title and the button.
      Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { ProvideGo({ onOpen(conversations[it].id) }) { PieceView(Threads(items = rows)) } }
    }
  }
}

/** The words of an answer for a list row: the plain text, not the code of a screen. */
private fun String.preview(): String = dev.medra.app.data.ReplySplit.of(this).let { listOf(it.before, it.after).firstOrNull { s -> s.isNotBlank() } ?: "·" }.lineSequence().first().take(90)

private fun Long.label(): String {
  val at = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault())
  return if (at.toLocalDate() == LocalDate.now()) at.format(DateTimeFormatter.ofPattern("HH:mm")) else at.format(DateTimeFormatter.ofPattern("d MMM"))
}
