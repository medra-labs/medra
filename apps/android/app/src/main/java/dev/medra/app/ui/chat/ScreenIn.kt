package dev.medra.app.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.medra.app.contract.Layout
import dev.medra.app.contract.Piece
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.Stagger
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.WipeIn
import dev.medra.app.ui.render.ChoiceGroup
import dev.medra.app.ui.render.PieceView

/**
 * A generated screen whose pieces come into focus one after another. A piece that is already there keeps its place
 * and changes where it is when the screen is edited, so only a piece that is new plays its entrance. [stale] are the
 * pieces still held from before the answer was begun again, shown as being fixed.
 */
@Composable
fun ScreenIn(piece: Piece, animate: Boolean, stagger: Stagger, stale: Set<Int> = emptySet()) {
  // The reply is a group in a column: its pieces come in one by one, laid out as the group would.
  val pieces = if (piece is Piece.Group && piece.layout != Layout.Row) piece.children else listOf(piece)
  // The buttons and rows right in the reply are one group, as they would be inside the group.
  ChoiceGroup(piece.id, pieces) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      // A piece held from before a retry is quieter until the new one takes its place (data/Held.kt).
      pieces.forEachIndexed { i, each -> key(i) { WipeIn(animate, stagger, Modifier.fixing(i in stale)) { PieceView(each) } } }
    }
  }
}

/**
 * What is being fixed: shown at [ChatSettings.fixingStrength] while [on], and back to full strength on the opening curve
 * once its new version is there. Every held part of an answer (its words and its pieces) goes through here.
 */
@Composable
fun Modifier.fixing(on: Boolean): Modifier {
  val motion = LocalMotion.current
  val strength by animateFloatAsState(if (on) LocalChatSettings.current.fixingStrength else 1f, motion.open(), label = "fixing")
  return if (strength >= 1f) this else this.graphicsLayer { alpha = strength }
}
