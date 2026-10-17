package dev.medra.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as Lucide
import dev.medra.app.data.AgentIcon

@DrawableRes
fun AgentIcon.drawable() =
  when (this) {
    AgentIcon.Sparkles -> Lucide.drawable.lucide_ic_sparkles
    AgentIcon.CalendarClock -> Lucide.drawable.lucide_ic_calendar_clock
    AgentIcon.Plane -> Lucide.drawable.lucide_ic_plane
    AgentIcon.GraduationCap -> Lucide.drawable.lucide_ic_graduation_cap
  }

/** An agent is a circle with the icon of what it does. */
@Composable
fun AgentAvatar(icon: AgentIcon, name: String, size: Dp = 48.dp, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  Box(modifier.size(size).background(colors.surface, CircleShape), contentAlignment = Alignment.Center) {
    Icon(painterResource(icon.drawable()), contentDescription = name, modifier = Modifier.size(size * 0.42f), tint = colors.onSurfaceVariant)
  }
}
