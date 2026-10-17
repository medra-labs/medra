package dev.medra.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as Lucide
import dev.medra.app.data.ChatThread
import dev.medra.app.data.SampleThreads
import dev.medra.app.data.Turn
import dev.medra.app.ui.components.AgentAvatar
import dev.medra.app.ui.components.AskTray
import dev.medra.app.ui.pieces.PieceView

@Composable
fun ChatScreen(title: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
  val thread = SampleThreads.byTitle(title) ?: return
  ChatScreen(thread, onBack, modifier)
}

@Composable
internal fun ChatScreen(thread: ChatThread, onBack: () -> Unit, modifier: Modifier = Modifier) {
  Column(modifier.fillMaxSize().padding(horizontal = 20.dp)) {
    Header(thread, onBack)
    LazyColumn(Modifier.weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      items(thread.turns) { TurnView(it) }
    }
    AskTray(Modifier.padding(vertical = 12.dp))
  }
}

@Composable
private fun Header(thread: ChatThread, onBack: () -> Unit) {
  Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    IconButton(onBack, Modifier.size(40.dp)) { Icon(painterResource(Lucide.drawable.lucide_ic_arrow_left), contentDescription = "Back", modifier = Modifier.size(20.dp)) }
    AgentAvatar(thread.icon, thread.agent, size = 40.dp)
    Column {
      Text(thread.agent, style = MaterialTheme.typography.bodyLarge)
      Text(thread.role, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

@Composable
private fun TurnView(turn: Turn) {
  val colors = MaterialTheme.colorScheme
  when (turn) {
    is Turn.You ->
      Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Text(
          turn.text,
          style = MaterialTheme.typography.bodyMedium,
          color = colors.onPrimary,
          modifier = Modifier.background(colors.primary, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 9.dp),
        )
      }
    is Turn.Agent ->
      Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(turn.text, style = MaterialTheme.typography.bodyLarge)
        turn.pieces.forEach { PieceView(it) }
      }
  }
}
