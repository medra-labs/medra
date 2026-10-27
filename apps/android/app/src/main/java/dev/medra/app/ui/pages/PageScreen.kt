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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import dev.medra.app.ui.components.FadingText
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.GeneratedPage
import dev.medra.app.R
import dev.medra.app.ui.chat.FailureLine
import dev.medra.app.ui.chat.ScreenIn
import dev.medra.app.ui.chat.fixing
import dev.medra.app.data.Stale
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
        dev.medra.app.ui.actions.TopBack(dev.medra.app.ui.actions.TopBackScreen.Page, onBack, gap = 12.dp)
        Box(Modifier.weight(1f).padding(end = 12.dp)) { FadingText(state.title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)) }
      }
    }
    Column(Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Spacer(Modifier.height(4.dp))
      PageContent(state, viewModel, stagger, onAsk)
      Box(Modifier.height(24.dp))
    }
  }
}

/**
 * What a page shows as it is written: its words, its screen and the words after it, the line that says what is still being
 * written, and the failure with its retry. The same for a page opened by a tap and for a glance at a selection
 * (ui/selection/Glance.kt), so both read and draw an answer the same way the chat does.
 */
@Composable
internal fun PageContent(state: PageState, viewModel: PageViewModel, stagger: Stagger, onAsk: (String) -> Unit) {
  val arriving = !state.cached
  // After a retry what showed stays, quieter, until the new text takes its place (data/Held.kt).
  val stale = if (state.working) state.stale else Stale()
  if (state.before.isNotEmpty()) dev.medra.app.ui.selection.MedraSelectable(state.before, Modifier.fixing(stale.before)) { WordsIn(state.before, MaterialTheme.typography.bodyLarge, animate = arriving) }
  state.screen.piece?.let { piece ->
    // Inside a page a piece can still open a page, or ask the agent: the conversation gets that as its next message.
    ProvideLive(state.screen.live) { ProvideSay({ said -> onAsk(said) }) { ProvideTap(viewModel::tap) { ScreenIn(piece, arriving, stagger, stale.pieces) } } }
  }
  if (state.after.isNotEmpty()) dev.medra.app.ui.selection.MedraSelectable(state.after, Modifier.fixing(stale.after)) { WordsIn(state.after, MaterialTheme.typography.bodyLarge, animate = arriving) }
  // The line under what has arrived says what is still being written: the server's own status (a tool), or how many of
  // the screen's pieces are on screen, so the page is seen to grow piece by piece.
  if (state.working) {
    val line = state.status ?: state.progress?.takeIf { it.shown < it.total }?.let { stringResource(R.string.page_writing_parts, it.shown + 1, it.total) } ?: stringResource(R.string.page_writing)
    StatusText(line, working = true, style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("page-status"))
  }
  FailureLine(if (state.failed) stringResource(R.string.page_failed) else null, state.working, canRetry = state.failed, onRetry = viewModel::retry)
}
