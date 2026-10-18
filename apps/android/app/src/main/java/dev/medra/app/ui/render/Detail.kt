package dev.medra.app.ui.render

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.medra.app.contract.Piece
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.close
import dev.medra.app.ui.motion.open

/**
 * The one child of a detail that [Piece.Detail.selected] names, and nothing while it names none. When the variable behind
 * it changes, the old child fades out and the new one in, and the block takes the new height on the open time, in place.
 * With reduced motion the change is instant. Only the child on show is composed.
 */
@Composable
fun PieceDetail(p: Piece.Detail) {
  val motion = LocalMotion.current
  val shown = p.selected?.takeIf { it in p.children.indices }
  AnimatedContent(
    shown,
    Modifier.fillMaxWidth(),
    transitionSpec = {
      if (motion.reduced) EnterTransition.None togetherWith ExitTransition.None
      else (fadeIn(motion.open()) togetherWith fadeOut(motion.close())).using(SizeTransform(clip = false) { _, _ -> motion.open() })
    },
    label = "detail",
  ) { i ->
    if (i != null && i in p.children.indices) PieceView(p.children[i]) else Box(Modifier)
  }
}
