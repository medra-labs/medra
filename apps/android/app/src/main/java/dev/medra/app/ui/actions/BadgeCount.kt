package dev.medra.app.ui.actions

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.ui.motion.ElasticEase

/** `Solid` is the one fill of a view. `Soft` sits on a surface tone. */
enum class BadgeVariant { Solid, Soft }

/**
 * A number in a badge, such as unread items (elastic-ui's BadgeCount). When it changes it turns into the new value
 * instead of being replaced, and the pill widens or narrows with it; past [max] it says `max+`. One digit makes a
 * circle, more widen it into a pill. It is announced as it changes.
 */
@Composable
fun BadgeCount(value: Int, modifier: Modifier = Modifier, max: Int = 99, variant: BadgeVariant = BadgeVariant.Solid, height: Dp = 20.dp) {
  val look = actionSettings()
  val colors = MaterialTheme.colorScheme
  val fill = if (variant == BadgeVariant.Solid) colors.primary else colors.surfaceContainer
  val ink = if (variant == BadgeVariant.Solid) colors.onPrimary else colors.onSurfaceVariant
  Box(
    modifier
      .semantics { liveRegion = LiveRegionMode.Polite }
      .clip(CircleShape)
      .background(fill)
      .animateContentSize(tween(look.widthMillis, easing = ElasticEase.Emphasized))
      .height(height)
      .defaultMinSize(minWidth = height)
      .padding(horizontal = 6.dp),
    contentAlignment = Alignment.Center,
  ) {
    MorphText(countText(value, max)) { Text(it, style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.Medium, color = ink, maxLines = 1) }
  }
}
