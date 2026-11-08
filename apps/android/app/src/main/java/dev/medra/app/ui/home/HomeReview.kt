package dev.medra.app.ui.home

import dev.medra.app.settings.HomeSettings

/** What a [HomeNote] says; the words for it are the caller's (the phone's screen, or the answer to an agent). */
enum class HomeNoteKind { Overlap, OutOfGrid, TooManyPieces, Crowded, EmptyPage }

/** One thing the review noticed: what, on which page (from 0) and which items it is about. */
data class HomeNote(val kind: HomeNoteKind, val page: Int, val ids: List<String> = emptyList())

private val HomeItem.isPiece: Boolean get() = this is HomeItem.Widget || this is HomeItem.Stack || this is HomeItem.Piece || this is HomeItem.Generic || this is HomeItem.Group || this is HomeItem.Block

/**
 * A deterministic look at the home, as `app_check` is for an app: pieces on top of each other, outside the grid, too many on
 * a page, a page nearly full, a page with nothing. It only advises: the layout is never changed and nothing is refused. The
 * limits are [HomeSettings.review].
 */
fun reviewHome(layout: HomeLayout, settings: HomeSettings = HomeSettings()): List<HomeNote> {
  val limits = settings.review
  val notes = ArrayList<HomeNote>()
  val columns = layout.columns.coerceAtLeast(1)
  val rows = layout.rows.coerceAtLeast(1)
  layout.pages.forEachIndexed { index, page ->
    val items = page.items
    for ((i, a) in items.withIndex()) {
      if (a.row < 0 || a.col < 0 || a.row + a.height > rows || a.col + a.width > columns) notes += HomeNote(HomeNoteKind.OutOfGrid, index, listOf(a.id))
      for (b in items.drop(i + 1)) if (a.overlaps(b.row, b.col, b.width, b.height)) notes += HomeNote(HomeNoteKind.Overlap, index, listOf(a.id, b.id))
    }
    val pieces = items.filter { it.item.isPiece }
    if (pieces.size > limits.maxPiecesPerPage) notes += HomeNote(HomeNoteKind.TooManyPieces, index, pieces.map { it.id })
    val cells = rows * columns
    val covered = pieces.sumOf { it.width * it.height }
    if (pieces.isNotEmpty() && covered.toDouble() / cells > limits.maxFill) notes += HomeNote(HomeNoteKind.Crowded, index, pieces.map { it.id })
    if (items.isEmpty() && limits.warnEmptyPages) notes += HomeNote(HomeNoteKind.EmptyPage, index)
  }
  return notes
}
