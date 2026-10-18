package dev.medra.app.ui.motion

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

/**
 * A section that opens from its header and folds back (elastic-ui's Collapsible and Accordion): it grows from nothing to
 * its content's height, and the content comes into focus once the height has nearly arrived. Closing, the content fades at
 * once and the height folds right after, faster. A section that is open when it first shows just shows: only opening and
 * closing it afterwards moves. With less motion it changes at once.
 */
@Composable
fun Disclosure(open: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  val motion = LocalMotion.current
  val look = LocalContainerMotion.current
  // Starting from the state it is in, so an open section has nothing to play.
  val state = remember { MutableTransitionState(open) }
  state.targetState = open
  AnimatedVisibility(
    state,
    modifier,
    enter = expandVertically(motion.tweenOrSnap(look.disclosureOpenMillis, 0, EaseEmphasized)),
    exit = shrinkVertically(motion.tweenOrSnap(look.disclosureCloseMillis, 0, EaseEmphasized)),
  ) {
    Column(
      Modifier.animateEnterExit(
        enter = fadeIn(motion.tweenOrSnap(look.waveItemMillis, look.disclosureContentDelayMillis, EaseSoft)),
        exit = fadeOut(motion.tweenOrSnap(look.disclosureContentOutMillis, 0, LinearEasing)),
      ),
    ) { content() }
  }
}
