package dev.medra.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.launch

/**
 * Whether the thread keeps its newest content in sight. It does from the start; the person scrolling up stops it, and
 * coming back to the end, sending a message or the "latest" button start it again.
 */
@Stable
class ThreadFollow {
  var on by mutableStateOf(true)

  /** A drag of the person's: towards older messages ([towardsOlder]) it lets go, and at the end ([atEnd]) it holds on again. */
  fun dragged(towardsOlder: Boolean, atEnd: Boolean) {
    if (towardsOlder) on = false else if (atEnd) on = true
  }
}

/**
 * The conversation's turns, one under another, with an empty item at the end that the thread scrolls to: while an answer
 * streams and the person is at the end, the list follows it; if they scrolled up it stays where it is and a small button
 * takes them to the latest. A new turn always goes to the end.
 */
@Composable
internal fun ChatThread(
  turns: List<ChatTurn>,
  list: LazyListState,
  modifier: Modifier = Modifier,
  follow: ThreadFollow = remember { ThreadFollow() },
  content: @Composable (Int, ChatTurn) -> Unit,
) {
  val scope = rememberCoroutineScope()
  val end = turns.size
  val watch = remember(list, follow) {
    object : NestedScrollConnection {
      override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        // A finger moving down shows older messages.
        if (source == NestedScrollSource.UserInput && available.y > 0f) follow.dragged(towardsOlder = true, atEnd = false)
        return Offset.Zero
      }

      override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && consumed.y < 0f) follow.dragged(towardsOlder = false, atEnd = !list.canScrollForward)
        return Offset.Zero
      }
    }
  }
  // Sending goes to the end, always.
  LaunchedEffect(turns.size) {
    if (turns.isNotEmpty()) {
      follow.on = true
      list.scrollToItem(end)
    }
  }
  // While it follows, each change of the newest turn (a word, a status, a card) keeps the end in sight.
  val newest = turns.lastOrNull()
  LaunchedEffect(newest) { if (follow.on && newest != null) list.scrollToItem(end) }
  // The thread also grows after the turn stopped changing: the steps open above the words once it is done, a card or a
  // screen comes into focus. Following, the end stays in sight through that too, so the last line of the answer never
  // stops under the edge (it read "dentro de la app, en" with the rest below).
  LaunchedEffect(list, follow) {
    snapshotFlow { follow.on && list.canScrollForward && !list.isScrollInProgress }.collect { behind ->
      if (behind) list.scrollToItem((list.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
    }
  }
  Box(modifier) {
    LazyColumn(Modifier.nestedScroll(watch), list, contentPadding = PaddingValues(top = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
      itemsIndexed(turns) { i, turn -> content(i, turn) }
      item(key = "end") { Spacer(Modifier.height(1.dp)) }
    }
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.chat_latest)
    AnimatedVisibility(!follow.on && list.canScrollForward, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp), enter = fadeIn(), exit = fadeOut()) {
      Box(
        Modifier.size(40.dp).clip(CircleShape).background(colors.surfaceContainer).border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), CircleShape)
          .pressTone(CircleShape) { follow.on = true; scope.launch { list.animateScrollToItem(end) } }
          .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
      ) { lucide("arrow-down")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurface) } }
    }
  }
}
