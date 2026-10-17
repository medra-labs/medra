package dev.medra.app.ui.chat

import dev.medra.app.ui.motion.sharedAskBar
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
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
import dev.medra.app.ui.components.TwoAnswers
import dev.medra.app.contract.Status
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.ProvideGo
import dev.medra.app.ui.render.PieceView
import dev.medra.app.ui.render.ProvideSay
import dev.medra.app.ui.render.ProvideTap
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.motion.Flight
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.ShimmerText
import dev.medra.app.ui.motion.Stagger
import dev.medra.app.ui.motion.WipeIn
import dev.medra.app.ui.motion.WordsIn

/** The person asks and the assistant answers with a screen that fills in as it is written. */
@Composable
fun ChatScreen(conversationId: String?, agent: String?, onExit: () -> Unit, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val viewModel: ChatViewModel = viewModel(key = conversationId ?: "new-${rememberSaveable { System.nanoTime() }}") { ChatViewModel(context.applicationContext, conversationId, agent) }
  val turns by viewModel.turns.collectAsStateWithLifecycle()
  val face by viewModel.agent.collectAsStateWithLifecycle()
  val list = rememberLazyListState()
  val motion = LocalMotion.current
  // The message that is travelling from the bar, and the two places the flight is measured against.
  var flight by remember { mutableStateOf<Flight?>(null) }
  var landing by remember { mutableStateOf<LayoutCoordinates?>(null) }
  var root by remember { mutableStateOf(Offset.Zero) }
  val origin = bubbleOrigin(Offset.Zero)
  BackHandler { onExit() }
  // A new answer opens at its first line, with the person's message just above it.
  LaunchedEffect(turns.size) { if (turns.isNotEmpty()) list.animateScrollToItem(turns.lastIndex) }
  // The keyboard pushes the bar up: with edge-to-edge the window no longer resizes for it.
  Box(modifier.fillMaxSize().onGloballyPositioned { root = it.positionInWindow() }) {
    Column(Modifier.fillMaxSize()) {
      // Who is talking stays in place while the conversation scrolls.
      Box(Modifier.padding(horizontal = 20.dp)) {
        ProvideGo({ onExit() }) { PieceView(Piece.Profile(name = face.name, role = "", icon = face.icon, back = 0, small = true, status = if (face.paused) Status.Paused else null)) }
      }
      LazyColumn(Modifier.weight(1f).padding(horizontal = 20.dp), list, contentPadding = PaddingValues(top = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        itemsIndexed(turns) { i, turn ->
          // Only an answer that is written now arrives with motion. One that comes back from storage is just there.
          val arriving = remember { turn.working }
          val stagger = remember { Stagger(motion.staggerMillis) }
          Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
              // While the message travels the bubble holds its place, unseen, and the flying one lands on it.
              SentBubble(turn.said, Modifier.graphicsLayer { alpha = if (flight?.index == i) 0f else 1f }.onGloballyPositioned { if (flight?.index == i) landing = it })
            }
            // The agent's words are plain text on the page. A screen sits between two stretches of them.
            if (turn.before.isNotEmpty()) SelectionContainer { WordsIn(turn.before, MaterialTheme.typography.bodyLarge, animate = arriving) }
            turn.screen.piece?.let { piece -> ProvideSay({ viewModel.interact(i, it) }) { ProvideTap({ viewModel.tap(i, it) }) { ScreenIn(piece, arriving, stagger) } } }
            if (turn.after.isNotEmpty()) SelectionContainer { WordsIn(turn.after, MaterialTheme.typography.bodyLarge, animate = arriving) }
            turn.asking?.let { ask -> Approval(ask) { viewModel.answer(i, it) } }
            turn.failure?.let { Failure(it, retry = if (turn.retry && i == turns.lastIndex) viewModel::retry else null) }
            if (turn.working && turn.asking == null && (turn.status != null || (turn.before.isEmpty() && turn.screen.piece == null))) WipeIn(true, null) { ShimmerText(turn.status ?: stringResource(R.string.making_answer)) }
          }
        }
        // Room at the end, so a short answer can sit at the top too.
        item { Box(Modifier.fillParentMaxHeight(1f)) }
      }
      Composer(
        working = turns.any { it.working },
        onSend = { message, at ->
          val index = turns.size
          val taken = viewModel.send(message)
          // With less motion asked for there is no flight: the bubble is simply in the thread.
          if (taken && !motion.reduced) { landing = null; flight = Flight(index, at - origin, message) }
          taken
        },
        onStop = viewModel::stop,
        modifier = Modifier.sharedAskBar().padding(horizontal = 20.dp, vertical = 12.dp),
      )
    }
    flight?.let { FlyingBubble(it, { landing }, { root }, { flight = null }) }
  }
}

@Composable
private fun Composer(working: Boolean, onSend: (String, Offset) -> Boolean, onStop: () -> Unit, modifier: Modifier = Modifier) {
  var text by rememberSaveable { mutableStateOf("") }
  // Where the typed text is, so a message can start its flight from there.
  var textAt by remember { mutableStateOf(Offset.Zero) }
  // What the person wrote stays in the bar until it is taken.
  val send = { if (onSend(text.trim(), textAt)) text = "" }
  Row(modifier.fillMaxWidth().heightIn(min = 52.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(26.dp)).padding(start = 20.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.weight(1f).padding(vertical = 12.dp).onGloballyPositioned { textAt = it.positionInWindow() }) {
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
    // While an answer is being written the arrow gives way to a stop button, and what was typed stays in the bar.
    if (working) lucide("square")?.let { Icon(it, stringResource(R.string.stop), Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable(onClick = onStop).padding(15.dp), tint = MaterialTheme.colorScheme.onPrimary) }
    else lucide("arrow-up")?.let { Icon(it, stringResource(R.string.send), Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable { send() }.padding(12.dp), tint = MaterialTheme.colorScheme.onPrimary) }
  }
}

/** A question the assistant waits on: what it wants to do, and the person's yes or no. */
@Composable
private fun Approval(ask: AssistantEvent.Ask, onAnswer: (Boolean) -> Unit) {
  val colors = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth().background(colors.surfaceVariant, RoundedCornerShape(22.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(ask.title, style = MaterialTheme.typography.titleMedium)
    val detail = plainDetail(ask.detail)
    if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    TwoAnswers(stringResource(R.string.allow), stringResource(R.string.not_now), { onAnswer(true) }, { onAnswer(false) })
  }
}

/** What went wrong, in plain words, with a way to send the message again when that can help. */
@Composable
private fun Failure(message: String, retry: (() -> Unit)?) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Meta(message, color = MaterialTheme.colorScheme.error)
    if (retry != null) Text(stringResource(R.string.retry), Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(onClick = retry).padding(horizontal = 4.dp, vertical = 13.dp), style = MaterialTheme.typography.labelLarge)
  }
}

private val keyPrefix = Regex("^[A-Za-z_][\\w.-]*: ")

/**
 * The arguments of a tool as the backend sends them are `key: value` lines. The question shows only the values, one per
 * line, under the tool's title. A line without a key is the rest of a value that spans lines.
 */
internal fun plainDetail(detail: String): String =
  detail.lineSequence().map { it.replace(keyPrefix, "") }.filter { it.isNotBlank() }.joinToString("\n")
