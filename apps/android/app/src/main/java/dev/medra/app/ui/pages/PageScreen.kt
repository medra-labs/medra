package dev.medra.app.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.GeneratedPage
import dev.medra.app.R
import dev.medra.app.ui.chat.FailureLine
import dev.medra.app.ui.chat.ScreenIn
import dev.medra.app.ui.feedback.StatusText
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.StickyHeader
import dev.medra.app.ui.motion.Stagger
import dev.medra.app.ui.motion.WordsIn
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.ProvideLive
import dev.medra.app.ui.render.ProvideSay
import dev.medra.app.ui.render.ProvideTap
import dev.medra.app.ui.render.lucide

/**
 * A page opened by a tap, over the conversation (docs/DECISIONS.md, "Tapping opens a page"). Its title shows at once and its
 * pieces come in as they are written, read by the same reader as the chat. Back is the system's, as on any screen: the page
 * draws no back button of its own beyond the header's arrow. A tap inside it on something that carries `@Open` opens the
 * next page ([onOpen]); one that asks the agent goes back to the conversation as its next message ([onAsk]).
 */
@Composable
fun PageScreen(key: GeneratedPage, onBack: () -> Unit, onOpen: (GeneratedPage) -> Unit, onAsk: (String) -> Unit, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val viewModel: PageViewModel = viewModel(key = key.toString()) { PageViewModel(context.applicationContext, key) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val motion = LocalMotion.current
  val scroll = rememberScrollState()
  val stagger = remember { Stagger(motion.staggerMillis) }
  LaunchedEffect(viewModel) { viewModel.next.collect(onOpen) }
  LaunchedEffect(viewModel) { viewModel.asks.collect(onAsk) }
  Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).then(modifier)) {
    StickyHeader(scrolled = scroll.value > 0) {
      Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        lucide("arrow-left")?.let { Icon(it, stringResource(R.string.back), Modifier.size(48.dp).clip(CircleShape).pressTone(CircleShape, onClick = onBack).padding(12.dp)) }
        Text(state.title, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    }
    Column(Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Spacer(Modifier.height(4.dp))
      val arriving = !state.cached
      if (state.before.isNotEmpty()) SelectionContainer { WordsIn(state.before, MaterialTheme.typography.bodyLarge, animate = arriving) }
      state.screen.piece?.let { piece ->
        // Inside a page a piece can still open a page, or ask the agent: the conversation gets that as its next message.
        ProvideLive(state.screen.live) { ProvideSay({ said -> onAsk(said) }) { ProvideTap(viewModel::tap) { ScreenIn(piece, arriving, stagger) } } }
      }
      if (state.after.isNotEmpty()) SelectionContainer { WordsIn(state.after, MaterialTheme.typography.bodyLarge, animate = arriving) }
      if (state.working) StatusText(state.status ?: stringResource(R.string.page_writing), working = true, style = MaterialTheme.typography.labelMedium)
      FailureLine(if (state.failed) stringResource(R.string.page_failed) else null, state.working, canRetry = state.failed, onRetry = viewModel::retry)
      Box(Modifier.height(24.dp))
    }
  }
}
