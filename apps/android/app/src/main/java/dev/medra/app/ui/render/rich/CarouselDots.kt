package dev.medra.app.ui.render.rich

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.animateDpAsState
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.press

/** The dots under a carousel: one per card, the one in view stretched. Arrows are left out; the row itself is dragged. */
@Composable
fun CarouselDots(count: Int, active: Int, modifier: Modifier = Modifier) {
  val look = LocalRichLook.current
  val motion = LocalMotion.current
  val colors = MaterialTheme.colorScheme
  Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(look.dotGap, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
    repeat(count) { i ->
      val on = i == active
      val width by animateDpAsState(if (on) look.dotSize * look.dotActiveStretch else look.dotSize, motion.press(), label = "dot")
      val tone by animateColorAsState(if (on) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.35f), motion.press(), label = "dotTone")
      Row(Modifier.width(width).height(look.dotSize).background(tone, CircleShape)) {}
    }
  }
}
