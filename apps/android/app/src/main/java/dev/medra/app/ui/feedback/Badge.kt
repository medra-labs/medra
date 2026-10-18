package dev.medra.app.ui.feedback

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.medra.app.ui.components.TextMorph
import dev.medra.app.ui.render.lucide

enum class BadgeVariant { Soft, Outline, Solid }

/** What a count reads as: the number, or the cap with a plus once it is past it. */
internal fun badgeCountText(value: Int, max: Int): String = if (value > max) "$max+" else value.toString()

/**
 * A small label for a status or a tag (elastic-ui's Badge): a pill with the label, and before it an [icon] or a [dot] in
 * a colour for a status or a category. Colour only where it means something: soft and outline are grey, solid is the
 * accent.
 */
@Composable
fun Badge(text: String, modifier: Modifier = Modifier, variant: BadgeVariant = BadgeVariant.Soft, small: Boolean = false, icon: String? = null, dot: Color? = null) {
  val colors = MaterialTheme.colorScheme
  val (fill, ink) = when (variant) {
    BadgeVariant.Soft -> colors.surfaceContainer to colors.onSurfaceVariant
    BadgeVariant.Outline -> Color.Transparent to colors.onSurfaceVariant
    BadgeVariant.Solid -> colors.primary to colors.onPrimary
  }
  var shape = modifier.height(if (small) 20.dp else 24.dp).background(fill, CircleShape)
  if (variant == BadgeVariant.Outline) shape = shape.border(1.dp, colors.outlineVariant, CircleShape)
  Row(shape.padding(horizontal = if (small) 8.dp else 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (small) 4.dp else 6.dp)) {
    if (dot != null) Box(Modifier.size(6.dp).background(dot, CircleShape))
    lucide(icon)?.let { Icon(it, null, Modifier.size(14.dp), tint = ink) }
    Text(text, color = ink, style = if (small) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium, maxLines = 1)
  }
}

/**
 * A number in a badge, such as unread items (elastic-ui's BadgeCount). When it changes, its digits roll to the new value
 * by place value, as every changing text does. A single digit makes a circle; more widen it into a pill. Past [max] it
 * reads `max+`.
 */
@Composable
fun BadgeCount(value: Int, modifier: Modifier = Modifier, max: Int = 99, variant: BadgeVariant = BadgeVariant.Solid, small: Boolean = false) {
  val colors = MaterialTheme.colorScheme
  val (fill, ink) = when (variant) {
    BadgeVariant.Soft -> colors.surfaceContainer to colors.onSurfaceVariant
    BadgeVariant.Outline -> Color.Transparent to colors.onSurfaceVariant
    BadgeVariant.Solid -> colors.primary to colors.onPrimary
  }
  val size = if (small) 20.dp else 24.dp
  var shape = modifier.defaultMinSize(minWidth = size, minHeight = size).background(fill, CircleShape)
  if (variant == BadgeVariant.Outline) shape = shape.border(1.dp, colors.outlineVariant, CircleShape)
  Box(shape.padding(horizontal = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }, contentAlignment = Alignment.Center) {
    TextMorph(badgeCountText(value, max), if (small) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium, color = ink)
  }
}
