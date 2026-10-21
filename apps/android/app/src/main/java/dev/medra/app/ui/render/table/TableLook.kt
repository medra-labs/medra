package dev.medra.app.ui.render.table

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.contract.ColumnKind

/**
 * How a table and a comparison look, as one typed setting with defaults (AGENTS.md: nothing a person could want to change
 * is fixed in code). The model chooses the options a piece offers; the colours and sizes are the piece's own and stay here.
 */
data class TableLook(
  /** The tray a table sits on, and the rows inside it. Every other row takes the raised tone. */
  val trayRadius: Dp = 18.dp,
  val trayPadding: Dp = 6.dp,
  val rowRadius: Dp = 10.dp,
  val cellPaddingX: Dp = 8.dp,
  val cellPaddingY: Dp = 7.dp,
  /** A table with at least this many text columns that would not fit side by side shows each row as a small card. */
  val cardsFromTextColumns: Int = 3,
  val cardRadius: Dp = 16.dp,
  /** Rows a table shows before "Ver más" when the model gives no fold. Null shows them all. */
  val tableFold: Int? = null,
  /** Rows a comparison shows before "Ver más" when the model gives no fold. */
  val compareFold: Int = 5,
  /** A fold that would hide fewer rows than this shows them all: "Ver 1 más" is not worth a tap. */
  val foldMinHidden: Int = 2,
  /**
   * A bar in a cell is a coloured line before its figure, with nothing behind it: its height, the least room its line gets,
   * the shortest a line is drawn, the gap before the figure, and how faint the smallest amount is (more is stronger).
   */
  val cellBarHeight: Dp = 6.dp,
  val cellBarMin: Dp = 56.dp,
  val cellBarLeast: Dp = 3.dp,
  val cellBarGap: Dp = 10.dp,
  val cellBarFaintest: Float = 0.45f,
  /** The share of a table's width its columns of bars take together, so the lines have room to differ. */
  val barColumnShare: Float = 0.5f,
  /** How much of the fill tone a highlighted row takes over its own ground; its words are semibold. */
  val highlightTint: Float = 0.16f,
  /** How much of the better end of the scale a winning value in words takes over the page. */
  val winnerTint: Float = 0.26f,
  /** A comparison's bars: their height, and the share of the best at or under which a value is at the worse end of the scale. */
  val compareBarHeight: Dp = 8.dp,
  val compareFloor: Double = 0.4,
  /** The widest a name or a figure beside a comparison's bar gets before it is cut. */
  val compareNameMax: Dp = 88.dp,
  val compareValueMax: Dp = 96.dp,
  val verdictRadius: Dp = 16.dp,
)

val LocalTableLook = staticCompositionLocalOf { TableLook() }

/** How many rows show before "Ver más": all of them unless a fold would hide at least [minHidden]. */
fun shownRows(count: Int, fold: Int?, minHidden: Int): Int = if (fold == null || fold < 1 || count - fold < minHidden) count else fold

/** Whether a table shows its rows as cards: as the model said, or when enough text columns would not fit side by side. */
fun showsCards(cards: Boolean?, kinds: List<ColumnKind>, natural: List<Float>, available: Float, fromTextColumns: Int): Boolean =
  cards ?: (kinds.count { it == ColumnKind.Text } >= fromTextColumns && natural.sum() > available)

/**
 * The width of each column. When every column fits on one line, each gets its own width and the room left is shared in
 * proportion. When they do not, each gives up room in proportion to what it can give, down to its [least] (a text column
 * wraps down to its longest word, a figure does not wrap). If even that is too wide, all shrink alike.
 */
fun columnWidths(natural: List<Float>, least: List<Float>, available: Float): List<Float> {
  val total = natural.sum()
  if (total <= 0f) return natural.map { available / natural.size.coerceAtLeast(1) }
  if (total <= available) return natural.map { it + (available - total) * it / total }
  val floors = natural.indices.map { minOf(least[it], natural[it]) }
  val floorSum = floors.sum()
  if (floorSum >= available) return floors.map { it * available / floorSum }
  val give = natural.indices.map { natural[it] - floors[it] }
  val giveSum = give.sum()
  val over = total - available
  return natural.indices.map { natural[it] - if (giveSum > 0f) over * give[it] / giveSum else 0f }
}
