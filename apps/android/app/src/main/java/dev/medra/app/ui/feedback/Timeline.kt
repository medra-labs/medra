package dev.medra.app.ui.feedback

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The line from a node to the next one, as the two heights it spans in the entry's own box: from the edge of its node to
 * the edge of the next entry's, which is a whole entry further down. The last entry draws none. Stopping at the nodes'
 * edges means they stay hollow over whatever is behind them (glass, the aurora), with nothing to hide the line with.
 */
internal fun timelineLine(last: Boolean, height: Float, nodeY: Float, radius: Float): Pair<Float, Float>? =
  if (last) null else (nodeY + radius) to (height + nodeY - radius)

/**
 * One entry of a timeline (elastic-ui's Timeline): a hollow node on a line that runs through all of them, and beside it
 * its content: the title, and if it needs one, a short line about it. Things that happened, in order: a career, a
 * project's milestones, what an assistant did on the way to an answer. [current] fills the node, for what is still going
 * on. [nodeCentre] is how far down the entry the node sits: level with the middle of its first line.
 */
@Composable
fun TimelineItem(
  modifier: Modifier = Modifier,
  last: Boolean = false,
  current: Boolean = false,
  nodeCentre: Dp = 10.dp,
  gap: Dp = 12.dp,
  content: @Composable () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val line = colors.outlineVariant
  val edge = colors.outline
  val fill = colors.onSurface
  Row(modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    Box(
      Modifier.width(12.dp).fillMaxHeight().drawBehind {
        val y = nodeCentre.toPx()
        val x = size.width / 2f
        val radius = 6.dp.toPx()
        timelineLine(last, size.height, y, radius)?.let { (from, to) -> drawLine(line, Offset(x, from), Offset(x, to), strokeWidth = 1.dp.toPx()) }
        if (current) drawCircle(fill, radius, Offset(x, y))
        else drawCircle(edge, radius - 0.5.dp.toPx(), Offset(x, y), style = Stroke(1.dp.toPx()))
      },
    )
    Column(Modifier.padding(bottom = if (last) 0.dp else gap)) { content() }
  }
}
