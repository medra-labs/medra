package dev.medra.app.ui.chat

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
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.fields.SearchMorph
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Box
import dev.medra.app.contract.Thread
import dev.medra.app.data.Conversation
import dev.medra.app.data.ConversationStore
import dev.medra.app.data.forgetDeletedMemory
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.shownTitle
import dev.medra.app.ui.motion.SoftText
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.Removals
import dev.medra.app.ui.actions.removalPlan
import dev.medra.app.settings.RemovalKind
import dev.medra.app.ui.feedback.AnimatedList
import dev.medra.app.ui.feedback.FirstLoad
import dev.medra.app.ui.feedback.Skeleton
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.Disclosure
import dev.medra.app.ui.render.Meta
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import dev.medra.app.settings.AvatarState
import dev.medra.app.ui.agents.AgentAvatar
import dev.medra.app.ui.agents.LocalAvatarSettings
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.render.rich.EmptyState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The saved conversations, newest first, each with its agent's avatar. A long press offers to delete one, in place. */
@Composable
fun ConversationsScreen(onOpen: (id: String, agent: String) -> Unit, onNew: () -> Unit, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val store = remember { ConversationStore(context.applicationContext) }
  val client = remember { AssistantClient() }
  // Null until the first read ends: that is the only moment with nothing to show, so the only one with a skeleton.
  var conversations by remember { mutableStateOf<List<Conversation>?>(null) }
  var deleting by remember { mutableStateOf<String?>(null) }
  // Deleted here and still within their Undo: out of the list until the toast's time is over, back if it is undone.
  var hidden by remember { mutableStateOf(emptySet<String>()) }
  val words = LocalChatSettings.current.titleWords
  // Read again each time the server can be reached again after it could not (batch V4).
  var reads by remember { mutableStateOf(0) }
  LaunchedEffect(Unit) { dev.medra.app.data.Connection.shared().recovered.collect { reads++ } }
  LaunchedEffect(reads) {
    conversations = withContext(Dispatchers.IO) { store.all() }
    // The server keeps every conversation: those started on another phone, by a routine or before a reinstall join the list,
    // and the server names them in the background, so a title that changed comes in softly where the old one was.
    val server = client.conversations() ?: return@LaunchedEffect
    conversations = withContext(Dispatchers.IO) { store.listed(server) }
    // A deletion whose memory the server could not forget then is asked again, now that it answers.
    withContext(Dispatchers.IO) { forgetDeletedMemory(store, client::forgetMemory) }
  }
  val scroll = rememberScrollState()
  var query by rememberSaveable { mutableStateOf("") }
  Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(R.string.conversations), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
      val label = stringResource(R.string.new_conversation)
      Box(
        Modifier.size(48.dp).background(MaterialTheme.colorScheme.primary, CircleShape).pressTone(CircleShape, onClick = onNew).semantics { contentDescription = label; role = Role.Button },
        contentAlignment = Alignment.Center,
      ) { lucide("square-pen")?.let { Icon(it, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimary) } }
    }
    SearchMorph(query, { query = it }, Modifier.padding(horizontal = 24.dp), label = stringResource(R.string.search_conversations))
    val saved = conversations
    // The list scrolls on its own, under the title and the search, across the whole width so its indicator sits at the
    // screen's edge and never over a row; the rows keep the page's margin inside it.
    Column(Modifier.weight(1f).fillMaxWidth().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 24.dp)) {
      FirstLoad(loading = saved == null, placeholder = { ConversationsSkeleton() }) {
        val all = saved.orEmpty().filter { it.id !in hidden && matches(it, query) }
        // The agent's name is in the preview only when the conversations are with different agents.
        val several = all.map { it.agentId }.distinct().size > 1
        AnimatedList(
          all,
          key = { it.id },
          spacing = 4.dp,
          empty = {
            if (query.isNotBlank()) Text(stringResource(R.string.no_conversations_match, query.trim()), Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else EmptyState(
              stringResource(R.string.no_conversations),
              icon = "messages-square",
              description = stringResource(R.string.no_conversations_hint),
            )
          },
        ) { c ->
          // One opened from inside an app says which, after the agent's name when that is shown.
          val who = listOf(if (several) c.agent else "", c.appName).filter { it.isNotBlank() }.joinToString(" · ")
          val row = Thread(title = c.shownTitle(words), text = c.turns.lastOrNull()?.text?.let(::rowPreview).orEmpty(), agent = who, icon = c.icon, time = c.updated.label())
          Column {
            ConversationRow(row, c.agentId, onLongClick = { deleting = c.id }, onClick = { if (deleting == c.id) deleting = null else onOpen(c.id, c.agentId) })
            // Asking whether to delete appears in the row's own place: its room opens and the words come into focus.
            // The long press opens one action in the row's place: Delete, which takes it away at once with Undo (ui/actions/Removals.kt).
            Disclosure(deleting == c.id) {
              val plan = removalPlan(RemovalKind.Conversation)
              val title = stringResource(plan.words)
              val detail = plan.detail?.let { stringResource(it) }
              Row(Modifier.fillMaxWidth().padding(start = 60.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MedraButton(
                  onClick = {
                    deleting = null
                    Removals.shared.remove(
                      RemovalKind.Conversation,
                      title,
                      detail,
                      hide = { hidden = hidden + c.id },
                      restore = { hidden = hidden - c.id },
                      // Gone from the phone once the Undo is over; then the server forgets what memory made of it.
                      commit = { withContext(Dispatchers.IO) { store.delete(c.id); forgetDeletedMemory(store, client::forgetMemory) }; true },
                    )
                  },
                  label = stringResource(R.string.delete),
                  icon = "trash-2",
                  variant = ButtonVariant.Tonal,
                  size = ButtonSize.Sm,
                )
                MedraButton(onClick = { deleting = null }, label = stringResource(R.string.keep), variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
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

/**
 * The words of an answer for a list row: the plain text, not the code of a screen. An answer that is only a screen (a
 * question card, a plan) has no words, and the row shows just who answered, with no mark standing in for them.
 */
internal fun rowPreview(answer: String): String = dev.medra.app.data.ReplySplit.of(answer).let { listOf(it.before, it.after).firstOrNull { s -> s.isNotBlank() } ?: "" }.trim().lineSequence().first().take(90)

private fun Long.label(): String {
  val at = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault())
  return if (at.toLocalDate() == LocalDate.now()) at.format(DateTimeFormatter.ofPattern("HH:mm")) else at.format(DateTimeFormatter.ofPattern("d MMM"))
}

/**
 * One saved conversation: its agent's avatar, the title and time, and a line of preview. The agent's name leads the preview
 * only when [Thread.agent] is not blank. Nothing runs in a saved conversation, so the avatar rests.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(t: Thread, agentId: String, onLongClick: () -> Unit, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(Modifier.fillMaxWidth().combinedClickable(onLongClick = onLongClick, onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    AgentAvatar(agentId, t.icon, AvatarState.Idle, LocalAvatarSettings.current.rowDp.dp)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        SoftText(t.title, MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), Modifier.weight(1f))
        Meta(t.time)
      }
      // With nothing to preview (a conversation kept on the server only, or an answer that is only a screen), the row is its
      // title alone, centred on the face, and no empty line is left under it.
      if (t.agent.isNotBlank() || t.text.isNotBlank()) FadingText(
        buildAnnotatedString {
          if (t.agent.isNotBlank()) { withStyle(SpanStyle(color = colors.onSurface)) { append(t.agent) }; append("  ") }
          withStyle(SpanStyle(color = colors.onSurfaceVariant)) { append(t.text) }
        },
        MaterialTheme.typography.bodyMedium,
        Modifier.fillMaxWidth(),
      )
    }
  }
}

/** Whether a conversation answers a search: every word of [query] is in its title, its app or anything said in it,
 * ignoring case and accents. An empty query keeps them all. */
internal fun matches(c: Conversation, query: String): Boolean {
  val words = fold(query).split(' ').filter { it.isNotBlank() }
  if (words.isEmpty()) return true
  val text = fold(listOf(c.title, c.appName, c.agent).plus(c.turns.flatMap { listOf(it.said, it.text) }).joinToString(" "))
  return words.all { it in text }
}

private fun fold(text: String): String =
  java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
