package dev.medra.app.ui.render.table

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.ui.components.FadingText
import dev.medra.app.contract.Better
import dev.medra.app.contract.ColumnKind
import dev.medra.app.contract.Piece
import dev.medra.app.ui.motion.Disclosure
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.barShares
import dev.medra.app.ui.render.better
import dev.medra.app.ui.render.columnKinds
import dev.medra.app.ui.render.compareBars
import dev.medra.app.ui.render.compareRow
import dev.medra.app.ui.render.dataColor
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.scaleColor
import dev.medra.app.ui.render.scaleShares

/** Figures line up: every digit takes the same width, so a column of numbers reads down its places. */
private fun TextStyle.figures() = copy(fontFeatureSettings = "tnum")

/** What a cell needs to draw itself: its column's kind and, for a bar or a scale, its share. */
private class Drawn(val kind: ColumnKind, val shares: List<Double?>?)

/**
 * A table. The base look is a tray with every other row in the raised tone, a strong first column and figures set right in
 * even digits. Each column draws as its kind says (columnKinds), a highlighted row takes the fill tone, rows become small
 * cards when the model asks or when enough text columns would not fit (showsCards), and rows past the fold wait behind
 * "Ver más". The colours are the piece's: the one data hue for bars, the scale from worse to better for more and less.
 */
@Composable
fun PieceTable(p: Piece.Table) {
  val look = LocalTableLook.current
  val columns = remember(p) {
    val kinds = columnKinds(p.columns.size, p.rows, p.kinds)
    kinds.mapIndexed { j, k ->
      val cells = p.rows.map { it.getOrNull(j) ?: "" }
      Drawn(k, when (k) { ColumnKind.Bar -> barShares(cells); ColumnKind.More, ColumnKind.Less -> scaleShares(cells, k.better()!!); else -> null })
    }
  }
  val shown = shownRows(p.rows.size, p.fold ?: look.tableFold, look.foldMinHidden)
  var open by rememberSaveable(p.rows.size, shown) { mutableStateOf(false) }
  val highlight = p.highlight?.takeIf { it in p.rows.indices }
  val typography = MaterialTheme.typography
  val body = typography.bodyMedium.figures()
  val label = typography.labelSmall
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (p.caption != null) Meta(p.caption, Modifier.padding(horizontal = 4.dp))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
      val density = LocalDensity.current
      val measurer = rememberTextMeasurer()
      val padX = with(density) { (look.cellPaddingX * 2).toPx() }
      // Each column's width on one line, and the least it can take: a text column wraps down to its longest word.
      val sizes = remember(p, body, label, density) {
        fun width(text: String, style: TextStyle) = if (text.isEmpty()) 0f else measurer.measure(text, style, maxLines = 1, softWrap = false).size.width + 2f // A pixel or two over what it measures, so a word that just fits is not broken by rounding.
        p.columns.indices.map { j ->
          val style = if (j == 0) body.copy(fontWeight = FontWeight.SemiBold) else body
          val cells = p.rows.map { it.getOrNull(j) ?: "" }
          val extra = with(density) {
            when (columns[j].kind) {
              ColumnKind.Bar -> (look.cellBarMin + look.cellBarGap).toPx()
              else -> 0f
            }
          }
          val natural = maxOf(width(p.columns[j], label), (cells.maxOfOrNull { width(it, style) } ?: 0f) + extra) + padX
          // A header never wraps, so a text column wraps its cells down to its longest word or its header, whichever is wider.
          val header = width(p.columns[j], label) + padX
          // A column of bars gives up its line first when room is short, down to a short line; its figures do not wrap.
          val least = when (columns[j].kind) {
            ColumnKind.Text -> maxOf(header, cells.flatMap { it.split(' ') }.maxOfOrNull { width(it, style) }?.plus(padX) ?: natural)
            ColumnKind.Bar -> maxOf(header, natural - with(density) { (look.cellBarMin - look.cellBarShortest).toPx() })
            else -> natural
          }
          natural to least
        }
      }
      // The figures beside the bars of a column take the width of the widest, so the bars line up.
      val figureWidths = remember(p, body, density) {
        p.columns.indices.map { j ->
          if (columns[j].kind != ColumnKind.Bar) 0.dp
          else with(density) { (p.rows.maxOfOrNull { r -> (r.getOrNull(j) ?: "").let { if (it.isEmpty()) 0 else measurer.measure(it, body, maxLines = 1, softWrap = false).size.width } } ?: 0).toDp() }
        }
      }
      val available = constraints.maxWidth - with(density) { (look.trayPadding * 2).toPx() }
      val kinds = columns.map { it.kind }
      if (showsCards(p.cards, kinds, sizes.map { it.first }, available, look.cardsFromTextColumns)) {
        val labelWidth = remember(p, label) { p.columns.drop(1).maxOfOrNull { measurer.measure(it, label, maxLines = 1, softWrap = false).size.width } ?: 0 }
        val labelDp = with(density) { minOf(labelWidth.toFloat(), constraints.maxWidth * 0.4f).toDp() }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          for (i in 0 until shown) TableCard(p, i, columns, figureWidths, i == highlight, labelDp)
          if (shown < p.rows.size) Disclosure(open) {
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { for (i in shown until p.rows.size) TableCard(p, i, columns, figureWidths, i == highlight, labelDp) }
          }
        }
      } else {
        // A column of bars takes about half the width, so its lines have room to differ.
        val widths = widenBars(columnWidths(sizes.map { it.first }, sizes.map { it.second }, available), sizes.map { it.second }, kinds, available * look.barColumnShare).map { with(density) { it.toDp() } }
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(look.trayRadius)).padding(look.trayPadding)) {
          Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp)) {
            p.columns.forEachIndexed { j, c ->
              Text(c, Modifier.width(widths[j]).padding(horizontal = look.cellPaddingX), style = label, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = if (kinds[j] == ColumnKind.Text) TextAlign.Start else TextAlign.End, maxLines = 1, softWrap = false)
            }
          }
          for (i in 0 until shown) TableRow(p, i, columns, figureWidths, widths, i == highlight)
          if (shown < p.rows.size) Disclosure(open) { Column { for (i in shown until p.rows.size) TableRow(p, i, columns, figureWidths, widths, i == highlight) } }
        }
      }
    }
    if (shown < p.rows.size && !open) MoreRows(p.rows.size - shown) { open = true }
  }
}

@Composable
private fun TableRow(p: Piece.Table, i: Int, columns: List<Drawn>, figureWidths: List<Dp>, widths: List<Dp>, highlighted: Boolean) {
  val look = LocalTableLook.current
  val colors = MaterialTheme.colorScheme
  val base = if (i % 2 == 0) colors.surfaceContainer else colors.surfaceVariant
  // The highlighted row takes a soft tone of the fill and semibold words, not the fill itself.
  val ground = if (highlighted) lerp(base, colors.primary, look.highlightTint) else base
  val ink = colors.onSurface
  Row(
    Modifier.fillMaxWidth().background(ground, RoundedCornerShape(look.rowRadius)).padding(vertical = look.cellPaddingY),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    p.columns.indices.forEach { j ->
      Box(Modifier.width(widths[j]).padding(horizontal = look.cellPaddingX), contentAlignment = if (columns[j].kind == ColumnKind.Text) Alignment.CenterStart else Alignment.CenterEnd) {
        Cell(p.rows[i].getOrNull(j) ?: "", columns[j], figureWidths[j], i, j == 0 || highlighted, ink, end = true)
      }
    }
  }
}

/** A row as a small card: its name on top, then each other column as a label and its value, read from top to bottom. */
@Composable
private fun TableCard(p: Piece.Table, i: Int, columns: List<Drawn>, figureWidths: List<Dp>, highlighted: Boolean, labelWidth: Dp) {
  val look = LocalTableLook.current
  val colors = MaterialTheme.colorScheme
  val ground = if (highlighted) lerp(colors.surfaceVariant, colors.primary, look.highlightTint) else colors.surfaceVariant
  val ink = colors.onSurface
  val row = p.rows[i]
  Column(Modifier.fillMaxWidth().background(ground, RoundedCornerShape(look.cardRadius)).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(row.getOrNull(0) ?: "", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = ink)
    for (j in 1 until p.columns.size) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Meta(p.columns[j], Modifier.width(labelWidth).padding(top = 2.dp), color = colors.onSurfaceVariant)
        Box(Modifier.weight(1f)) { Cell(row.getOrNull(j) ?: "", columns[j], figureWidths[j], i, highlighted, ink, end = false) }
      }
    }
  }
}

/**
 * One cell as its column's kind draws it. A bar is a coloured line before its figure with nothing behind it, its length the
 * amount and stronger for more; a scale colours the figure itself. [strong] sets the words semibold: the row's name, or a
 * highlighted row.
 */
@Composable
private fun Cell(text: String, column: Drawn, figureWidth: Dp, i: Int, strong: Boolean, ink: Color, end: Boolean) {
  val look = LocalTableLook.current
  val body = MaterialTheme.typography.bodyMedium
  val share = column.shares?.getOrNull(i)
  val weight = if (strong) FontWeight.SemiBold else FontWeight.Normal
  when (column.kind) {
    ColumnKind.Text -> Text(text, style = body, color = ink, fontWeight = weight)
    ColumnKind.Number -> Text(text, style = body.figures(), color = ink, fontWeight = weight, textAlign = if (end) TextAlign.End else TextAlign.Start)
    ColumnKind.Bar -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(look.cellBarGap)) {
      val hue = dataColor()
      Box(Modifier.weight(1f)) {
        if (share != null) Box(Modifier.fillMaxWidth(share.toFloat()).widthIn(min = look.cellBarLeast).height(look.cellBarHeight).clip(CircleShape).background(hue.copy(alpha = look.cellBarFaintest + (1 - look.cellBarFaintest) * share.toFloat())))
      }
      Text(text, Modifier.width(figureWidth), style = body.figures(), color = ink, fontWeight = weight, textAlign = TextAlign.End, maxLines = 1, softWrap = false)
    }
    ColumnKind.More, ColumnKind.Less ->
      Text(text, style = body.figures(), color = share?.let(::scaleColor) ?: ink, fontWeight = if (share != null) FontWeight.SemiBold else weight, maxLines = 1, softWrap = false)
  }
}

/** "Ver 4 más": the rows past the fold open in place, and the line goes. */
@Composable
private fun MoreRows(hidden: Int, onOpen: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.pressTone(RoundedCornerShape(10.dp), onClick = onOpen).padding(horizontal = 8.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(stringResource(R.string.rows_more, hidden), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    lucide("chevron-down")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant) }
  }
}

/** The scale drawn once beside what uses it, with its two ends written on it. */
/**
 * Two or three options across rows. A row whose values start with a figure, and that says which way is better (or which
 * value wins), draws them as paired bars: the length is the amount, the colour where it sits from worse to better against
 * the best of the row, and words after a figure stay under its bar. A row of words sets the values side by side and tints the winner. Rows past the fold wait behind "Ver más", and a verdict
 * closes it: one line, or one tile per option.
 */
@Composable
fun PieceCompare(p: Piece.Compare) {
  val look = LocalTableLook.current
  val colors = MaterialTheme.colorScheme
  val small = MaterialTheme.typography.bodySmall
  val label = MaterialTheme.typography.labelSmall.figures()
  val figures = remember(p) { p.rows.map { compareRow(it.values, it.best, it.better) } }
  val bars = remember(figures, look.compareFloor) { figures.map { f -> f?.let { compareBars(it.figures, it.better, look.compareFloor) } } }
  val shown = shownRows(p.rows.size, p.fold ?: look.compareFold, look.foldMinHidden)
  var open by rememberSaveable(p.rows.size, shown) { mutableStateOf(false) }
  val density = LocalDensity.current
  val measurer = rememberTextMeasurer()
  // The names and figures beside the bars take the room the widest one needs, up to a limit.
  val (nameWidth, valueWidth) = remember(p, label, density) {
    fun widest(texts: List<String>) = with(density) { (texts.maxOfOrNull { measurer.measure(it, label, maxLines = 1, softWrap = false).size.width } ?: 0).toDp() }
    val numeric = figures.filterIndexed { i, _ -> bars[i] != null }.filterNotNull()
    minOf(widest(p.columns), look.compareNameMax) to minOf(widest(numeric.flatMap { it.figures }), look.compareValueMax)
  }
  // Rows of words need the names above their columns, once, just before the first of them; bars carry the names beside them.
  val firstWords = bars.indexOfFirst { it == null }

  @Composable
  fun CompareLine(i: Int) {
    val r = p.rows[i]
    val b = bars[i]
    val f = figures[i]
    if (b != null && f != null) {
      Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.Bottom) {
          Text(r.label, Modifier.weight(1f), style = small, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
          if (f.better == Better.Less) Meta(stringResource(R.string.less_is_better))
        }
        f.figures.forEachIndexed { j, v ->
          Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FadingText(p.columns.getOrNull(j) ?: "", Modifier.width(nameWidth), style = label, color = colors.onSurfaceVariant)
            // The bar alone, with nothing behind it: its length is the amount.
            Box(Modifier.weight(1f).height(look.compareBarHeight)) {
              Box(Modifier.fillMaxWidth(b[j].width.toFloat().coerceIn(0.02f, 1f)).fillMaxHeight().clip(CircleShape).background(scaleColor(b[j].score)))
            }
            FadingText(v, Modifier.width(valueWidth), style = label, color = colors.onSurface, textAlign = TextAlign.End)
          }
          // Words that came after the figure ("carga lenta") sit under its bar.
          if (f.notes[j].isNotBlank()) Meta(f.notes[j], Modifier.padding(start = nameWidth + 8.dp))
        }
      }
    } else {
      if (i == firstWords) Row(Modifier.fillMaxWidth().padding(top = if (i == 0) 0.dp else 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        p.columns.forEach { Text(it, Modifier.weight(1f).padding(horizontal = 8.dp), style = small, fontWeight = FontWeight.SemiBold) }
      }
      // The label sits above its values, so a cell has the full width of its column and not what a label leaves.
      Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Meta(r.label, Modifier.padding(horizontal = 8.dp))
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          r.values.forEachIndexed { j, v ->
            val best = r.best == j
            Text(
              v,
              Modifier.weight(1f).fillMaxHeight().then(if (best) Modifier.background(lerp(colors.background, scaleColor(1.0), look.winnerTint), RoundedCornerShape(12.dp)) else Modifier).padding(horizontal = 8.dp, vertical = 6.dp),
              style = small,
              color = if (best) colors.onSurface else colors.onSurfaceVariant,
              fontWeight = if (best) FontWeight.SemiBold else FontWeight.Normal,
            )
          }
        }
      }
    }
  }

  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    for (i in 0 until shown) CompareLine(i)
    if (shown < p.rows.size) {
      Disclosure(open) { Column { for (i in shown until p.rows.size) CompareLine(i) } }
      if (!open) MoreRows(p.rows.size - shown) { open = true }
    }
    Verdict(p.columns, p.verdict)
  }
}

/** The verdict: one line under the comparison, or a tile per option with its name and when to pick it. */
@Composable
private fun Verdict(columns: List<String>, verdict: List<String>?) {
  if (verdict.isNullOrEmpty()) return
  val look = LocalTableLook.current
  val colors = MaterialTheme.colorScheme
  if (verdict.size == 1) {
    Text(verdict[0], Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
    return
  }
  val named = verdict.size == columns.size
  Row(Modifier.fillMaxWidth().padding(top = 10.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    verdict.forEachIndexed { i, v ->
      Column(Modifier.weight(1f).fillMaxHeight().background(colors.surfaceVariant, RoundedCornerShape(look.verdictRadius)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (named) Text(columns[i], style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
        Text(v, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
      }
    }
  }
}
