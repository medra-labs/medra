package dev.medra.app.ui.render

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.medra.app.contract.Piece
import dev.medra.app.ui.motion.LocalOpenMotion
import dev.medra.app.ui.motion.softWipe
import dev.medra.app.ui.motion.staggered
import dev.medra.app.ui.render.rich.RichCompare
import dev.medra.app.ui.render.basic.BasicForm
import dev.medra.app.ui.render.rich.RichDays
import dev.medra.app.ui.render.rich.RichHero
import dev.medra.app.ui.render.rich.RichRing
import dev.medra.app.ui.render.rich.RichSlots

/** Draws one piece of the contract. The `when` has no else: a piece added to the contract fails to compile until it is drawn. */
@Composable
fun PieceView(piece: Piece) {
  when (piece) {
    is Piece.Text -> PieceText(piece)
    is Piece.Heading -> PieceHeading(piece)
    is Piece.Stat -> PieceStat(piece)
    is Piece.Badge -> PieceBadge(piece)
    is Piece.Button -> PieceButton(piece)
    is Piece.Progress -> PieceProgress(piece)
    is Piece.Row -> PieceRow(piece)
    is Piece.Callout -> PieceCallout(piece)
    is Piece.Choice -> PieceChoice(piece)
    is Piece.Chat -> PieceChat(piece)
    is Piece.Hero -> RichHero(piece)
    is Piece.Timeline -> PieceTimeline(piece)
    is Piece.Bars -> PieceBars(piece)
    is Piece.Note -> PieceNote(piece)
    is Piece.Table -> PieceTable(piece)
    is Piece.Line -> PieceLine(piece)
    is Piece.Tabs -> PieceTabs(piece)
    is Piece.Carousel -> PieceCarousel(piece)
    is Piece.Checklist -> PieceChecklist(piece)
    is Piece.Compare -> RichCompare(piece)
    is Piece.Form -> BasicForm(piece.fields, id = piece.id)
    is Piece.Ask -> PieceAsk(piece)
    is Piece.Chips -> PieceChips(piece)
    is Piece.Profile -> PieceProfile(piece)
    is Piece.Route -> PieceRoute(piece)
    is Piece.Photo -> PiecePhoto(piece)
    is Piece.Meter -> PieceMeter(piece)
    is Piece.Metric -> PieceMetric(piece)
    is Piece.Search -> PieceSearch(piece)
    is Piece.Threads -> PieceThreads(piece)
    is Piece.Ring -> RichRing(piece)
    is Piece.Scale -> PieceScale(piece)
    is Piece.Days -> RichDays(piece)
    is Piece.Slots -> RichSlots(piece)
    is Piece.Map -> PieceMap(piece)
    is Piece.Timer -> dev.medra.app.ui.render.apps.PieceTimer(piece)
    is Piece.Fill -> dev.medra.app.ui.render.apps.PieceFill(piece)
    is Piece.Presets -> dev.medra.app.ui.render.apps.PiecePresets(piece)
    is Piece.Calendar -> dev.medra.app.ui.render.apps.PieceCalendar(piece)
    is Piece.Faces -> dev.medra.app.ui.render.apps.PieceFaces(piece)
    is Piece.Tags -> dev.medra.app.ui.render.apps.PieceTags(piece)
    is Piece.Lines -> dev.medra.app.ui.render.apps.PieceLines(piece)
    is Piece.Sets -> dev.medra.app.ui.render.apps.PieceSets(piece)
    is Piece.Card -> PieceCard(piece)
    is Piece.Group -> PieceGroup(piece)
    is Piece.Detail -> PieceDetail(piece)
  }
}

/** The index of the last message the person wrote: a new answer opens there, with the question just above it. */
fun threadTop(blocks: List<Piece>): Int {
  val mine = blocks.indexOfLast { it is Piece.Chat && it.messages.firstOrNull()?.from == dev.medra.app.contract.Sender.You }
  return if (mine >= 0) mine else 0
}

/** A scrolling page. A conversation opens on its newest answer. */
@Composable
fun ScrollingPage(blocks: List<Piece>, go: (Int) -> Unit, modifier: Modifier = Modifier, key: Any? = null) {
  val state = androidx.compose.foundation.lazy.rememberLazyListState()
  androidx.compose.runtime.LaunchedEffect(key) { state.scrollToItem(threadTop(blocks)) }
  ProvideGo(go) {
    androidx.compose.foundation.lazy.LazyColumn(modifier.fillMaxWidth(), state, verticalArrangement = Arrangement.spacedBy(12.dp)) {
      items(blocks.size) { PieceView(blocks[it]) }
      item { androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp)) }
    }
  }
}

/**
 * A page: its pieces one under another. A tap that names a step calls [go] with it. With [reveal] the pieces wipe in
 * one after another as it goes from 0 to 1, and out again top to bottom when [leaving]; [keepFirst] leaves the first
 * one, a photo, in place from the start so the card that was tapped can grow into it.
 */
@Composable
fun PageView(
  blocks: List<Piece>,
  go: (Int) -> Unit,
  modifier: Modifier = Modifier,
  reveal: (() -> Float)? = null,
  leaving: () -> Boolean = { false },
  keepFirst: Boolean = false,
) {
  val look = LocalOpenMotion.current
  ProvideGo(go) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      blocks.forEachIndexed { i, block ->
        if (reveal == null || (keepFirst && i == 0)) PieceView(block)
        else {
          val n = blocks.size
          // On the way out the first piece goes first, so the order is mirrored.
          val progress = { staggered(reveal(), if (leaving()) n - 1 - i else i, n, look.blockOverlap) }
          Box(Modifier.softWipe(progress, leaving, look.wipeEdge)) { PieceView(block) }
        }
      }
    }
  }
}
