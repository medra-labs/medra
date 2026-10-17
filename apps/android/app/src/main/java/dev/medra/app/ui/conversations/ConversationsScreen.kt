package dev.medra.app.ui.conversations

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.composables.icons.lucide.R as Lucide
import dev.medra.app.R
import dev.medra.app.data.AgentIcon
import dev.medra.app.data.Conversation
import dev.medra.app.data.SampleConversations
import dev.medra.app.ui.components.FadingText

@Composable
fun ConversationsScreen(modifier: Modifier = Modifier, viewModel: ConversationsViewModel = viewModel { ConversationsViewModel(SampleConversations()) }) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  ConversationsScreen(state = state, onFilter = viewModel::select, modifier = modifier)
}

@Composable
internal fun ConversationsScreen(state: ConversationsUiState, onFilter: (String?) -> Unit, modifier: Modifier = Modifier) {
  Column(modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Text(stringResource(R.string.conversations), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 24.dp))
    SearchTray()
    FilterChips(state.agents, state.filter, onFilter)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) { items(state.conversations, key = { it.title }) { ConversationRow(it) } }
  }
}

/** The tray to search the conversations. It does nothing yet. */
@Composable
private fun SearchTray() {
  Row(
    Modifier.fillMaxWidth().height(48.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(percent = 50)).padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icon(painterResource(Lucide.drawable.lucide_ic_search), contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(stringResource(R.string.search_conversations), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
private fun FilterChips(agents: List<String>, selected: String?, onSelect: (String?) -> Unit) {
  LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    item { Chip(stringResource(R.string.all), selected == null) { onSelect(null) } }
    items(agents) { Chip(it, selected == it) { onSelect(it) } }
  }
}

@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Text(
    text = label,
    style = MaterialTheme.typography.labelLarge,
    color = if (on) colors.onPrimary else colors.onSurface,
    modifier = Modifier.background(if (on) colors.primary else colors.surfaceContainer, CircleShape).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp),
  )
}

@Composable
private fun ConversationRow(conversation: Conversation) {
  val colors = MaterialTheme.colorScheme
  Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Box(Modifier.size(48.dp).background(colors.surface, CircleShape), contentAlignment = Alignment.Center) {
      Icon(painterResource(conversation.icon.drawable()), contentDescription = conversation.agent, modifier = Modifier.size(20.dp), tint = colors.onSurfaceVariant)
    }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        FadingText(
          AnnotatedString(conversation.title),
          MaterialTheme.typography.bodyLarge.copy(fontWeight = if (conversation.unread > 0) FontWeight.SemiBold else FontWeight.Medium),
          Modifier.weight(1f),
        )
        Text(conversation.time, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
      }
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        FadingText(preview(conversation, colors.onSurface, colors.onSurfaceVariant), MaterialTheme.typography.bodyMedium, Modifier.weight(1f))
        if (conversation.unread > 0) {
          Text(
            text = conversation.unread.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = colors.onPrimary,
            modifier = Modifier.background(colors.primary, CircleShape).padding(horizontal = 7.dp, vertical = 2.dp),
          )
        }
      }
    }
  }
}

private fun preview(c: Conversation, agent: androidx.compose.ui.graphics.Color, text: androidx.compose.ui.graphics.Color) =
  buildAnnotatedString {
    withStyle(SpanStyle(color = agent)) { append(c.agent) }
    append("  ")
    withStyle(SpanStyle(color = text)) { append(c.text) }
  }

@DrawableRes
private fun AgentIcon.drawable() =
  when (this) {
    AgentIcon.Sparkles -> Lucide.drawable.lucide_ic_sparkles
    AgentIcon.CalendarClock -> Lucide.drawable.lucide_ic_calendar_clock
    AgentIcon.Plane -> Lucide.drawable.lucide_ic_plane
    AgentIcon.GraduationCap -> Lucide.drawable.lucide_ic_graduation_cap
  }
