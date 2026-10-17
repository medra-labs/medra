package dev.medra.app.ui.render

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.medra.app.contract.Piece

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
    is Piece.Hero -> PieceHero(piece)
    is Piece.Timeline -> PieceTimeline(piece)
    is Piece.Bars -> PieceBars(piece)
    is Piece.Note -> PieceNote(piece)
    is Piece.Table -> PieceTable(piece)
    is Piece.Line -> PieceLine(piece)
    is Piece.Tabs -> Pills(piece.options.map { it.label to it.to }, piece.options.indexOfFirst { it.selected == true })
    is Piece.Carousel -> PieceCarousel(piece)
    is Piece.Checklist -> PieceChecklist(piece)
    is Piece.Compare -> PieceCompare(piece)
    is Piece.Form -> PieceForm(piece)
    is Piece.Ask -> PieceAsk(piece)
    is Piece.Chips -> Pills(piece.options.map { it.label to it.to }, piece.options.indexOfFirst { it.selected == true })
    is Piece.Profile -> PieceProfile(piece)
    is Piece.Route -> PieceRoute(piece)
    is Piece.Photo -> PiecePhoto(piece)
    is Piece.Meter -> PieceMeter(piece)
    is Piece.Metric -> PieceMetric(piece)
    is Piece.Search -> PieceSearch(piece)
    is Piece.Threads -> PieceThreads(piece)
    is Piece.Ring -> PieceRing(piece)
    is Piece.Scale -> PieceScale(piece)
    is Piece.Days -> PieceDays(piece)
    is Piece.Slots -> PieceSlots(piece)
    is Piece.Map -> PieceMap(piece)
    is Piece.Card -> PieceCard(piece)
    is Piece.Group -> PieceGroup(piece)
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

/** A page: its pieces one under another. A tap that names a step calls [go] with it. */
@Composable
fun PageView(blocks: List<Piece>, go: (Int) -> Unit, modifier: Modifier = Modifier) {
  ProvideGo(go) { Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) { blocks.forEach { PieceView(it) } } }
}
