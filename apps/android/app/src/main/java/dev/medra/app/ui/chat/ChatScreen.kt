package dev.medra.app.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.data.AssistantEvent
import dev.medra.app.contract.Piece
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.ProvideGo
import dev.medra.app.ui.render.PieceView
import dev.medra.app.ui.render.ProvideSay
import dev.medra.app.ui.render.ProvideTap
import dev.medra.app.ui.render.lucide

/** The person asks and the assistant answers with a screen that fills in as it is written. */
@Composable
fun ChatScreen(conversationId: String?, onExit: () -> Unit, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val viewModel: ChatViewModel = viewModel(key = conversationId ?: "new-${rememberSaveable { System.nanoTime() }}") { ChatViewModel(context.applicationContext, conversationId) }
  val turns by viewModel.turns.collectAsStateWithLifecycle()
  val agent by viewModel.agent.collectAsStateWithLifecycle()
  val list = rememberLazyListState()
  BackHandler { onExit() }
  // A new answer opens at its first line, with the person's message just above it.
  LaunchedEffect(turns.size) { if (turns.isNotEmpty()) list.animateScrollToItem(turns.lastIndex) }
  // The keyboard pushes the bar up: with edge-to-edge the window no longer resizes for it.
  Column(modifier.fillMaxSize().imePadding()) {
    // Who is talking stays in place while the conversation scrolls.
    agent?.let { face ->
      Box(Modifier.padding(horizontal = 20.dp)) {
        ProvideGo({ onExit() }) { PieceView(Piece.Profile(name = face.name, role = "", icon = face.icon, back = 0, small = true)) }
      }
    }
    LazyColumn(Modifier.weight(1f).padding(horizontal = 20.dp), list, contentPadding = PaddingValues(top = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
      itemsIndexed(turns) { i, turn ->
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Text(turn.said, Modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyLarge)
          }
          // The agent's words are plain text on the page. A screen sits between two stretches of them.
          if (turn.before.isNotEmpty()) SelectionContainer { Text(turn.before, style = MaterialTheme.typography.bodyLarge) }
          turn.screen.piece?.let { piece -> ProvideSay({ viewModel.interact(i, it) }) { ProvideTap({ viewModel.tap(i, it) }) { PieceView(piece) } } }
          if (turn.after.isNotEmpty()) SelectionContainer { Text(turn.after, style = MaterialTheme.typography.bodyLarge) }
          turn.asking?.let { ask -> Approval(ask) { viewModel.answer(i, it) } }
          turn.failure?.let { Meta(it, color = MaterialTheme.colorScheme.error) }
          if (turn.working && turn.asking == null && turn.before.isEmpty() && turn.screen.piece == null) Meta(turn.status ?: "…")
        }
      }
      // Room at the end, so a short answer can sit at the top too.
      item { Box(Modifier.fillParentMaxHeight(1f)) }
    }
    Composer(onSend = viewModel::send, Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
  }
}

@Composable
private fun Composer(onSend: (String) -> Boolean, modifier: Modifier = Modifier) {
  var text by rememberSaveable { mutableStateOf("") }
  // What the person wrote stays in the bar until it is taken.
  val send = { if (onSend(text.trim())) text = "" }
  Row(modifier.fillMaxWidth().heightIn(min = 52.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(26.dp)).padding(start = 20.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
      if (text.isEmpty()) Text(stringResource(R.string.ask), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      BasicTextField(
        text,
        { text = it },
        Modifier.fillMaxWidth(),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
        maxLines = 5,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { send() }),
      )
    }
    lucide("arrow-up")?.let { Icon(it, stringResource(R.string.send), Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable { send() }.padding(12.dp), tint = MaterialTheme.colorScheme.onPrimary) }
  }
}

/** A question the assistant waits on: what it wants to do, and the person's yes or no. */
@Composable
private fun Approval(ask: AssistantEvent.Ask, onAnswer: (Boolean) -> Unit) {
  val colors = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth().background(colors.surfaceVariant, RoundedCornerShape(22.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(ask.title, style = MaterialTheme.typography.titleMedium)
    if (ask.detail.isNotBlank()) Text(ask.detail, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      AnswerButton(stringResource(R.string.allow), colors.primary, colors.onPrimary) { onAnswer(true) }
      AnswerButton(stringResource(R.string.not_now), colors.surfaceContainer, colors.onSurface) { onAnswer(false) }
    }
  }
}

/** One of the two answers of a question. It is 48 dp tall so a thumb finds it. */
@Composable
private fun AnswerButton(label: String, fill: androidx.compose.ui.graphics.Color, ink: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
  Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).background(fill).clickable(onClick = onClick).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
    Text(label, style = MaterialTheme.typography.labelLarge, color = ink)
  }
}
