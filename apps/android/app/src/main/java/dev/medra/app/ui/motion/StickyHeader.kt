package dev.medra.app.ui.motion

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp

/**
 * A bar held at the top while the page scrolls under it (elastic-ui's StickyHeader): nothing moves to make room for it, and
 * a hairline appears under it only once the page has moved, easing in on the glide curve. The page's own colour already
 * lies behind it here, so there is no veil or blur to add.
 */
@Composable
fun StickyHeader(scrolled: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  val motion = LocalMotion.current
  val line by animateFloatAsState(if (scrolled) 1f else 0f, motion.tweenOrSnap(LocalContainerMotion.current.stickyLineMillis, 0, EaseGlide), label = "sticky-line")
  val color = MaterialTheme.colorScheme.outlineVariant
  Box(modifier.fillMaxWidth().drawBehind { if (line > 0f) drawLine(color.copy(alpha = color.alpha * line), Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx()) }) { content() }
}
