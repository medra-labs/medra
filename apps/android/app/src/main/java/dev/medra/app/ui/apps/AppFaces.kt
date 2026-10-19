package dev.medra.app.ui.apps

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.MedraApp
import dev.medra.app.settings.AppsSettings
import dev.medra.app.ui.motion.opensFrom
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide

/** Opens one of the person's apps in its own task, growing out of the piece that was tapped (marked with [appOriginKey]). */
val LocalOpenApp = staticCompositionLocalOf<(String) -> Unit> { {} }

/** What the person sets about apps, for the pieces that draw them. */
val LocalAppsSettings = staticCompositionLocalOf { AppsSettings() }

/**
 * A Medra app's icon: its template's glyph on a quiet tone, in the round shape the installed apps take on the home, so it sits among
 * them on the home as one of them. It is not violet: an app is not an agent at work. Paused, it is dimmed.
 */
@Composable
fun MiniAppIcon(icon: String, size: Dp, modifier: Modifier = Modifier, paused: Boolean = false, tone: Color = MaterialTheme.colorScheme.surfaceVariant) {
  val look = LocalAppsSettings.current
  val colors = MaterialTheme.colorScheme
  val shape = remember(size, look.iconCorner) { RoundedCornerShape(size * look.iconCorner) }
  Box(modifier.size(size).alpha(if (paused) look.pausedAlpha else 1f).background(tone, shape), contentAlignment = Alignment.Center) {
    val glyph = lucide(icon)
    val fallback = lucide("layout-grid")
    (glyph ?: fallback)?.let { Icon(it, null, Modifier.size(size * look.glyphShare), tint = colors.onSurface) }
  }
}

/** The line a made app leaves in the conversation: its icon and "Made Water". A tap opens the app out of the line. */
@Composable
fun MadeAppLine(app: MedraApp, modifier: Modifier = Modifier) {
  val open = LocalOpenApp.current
  val key = appOriginKey(app.id)
  Row(
    modifier.opensFrom(key, 14.dp).pressTone(RoundedCornerShape(14.dp)) { open(app.id) }.padding(vertical = 6.dp, horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    MiniAppIcon(app.icon, 28.dp, paused = app.paused)
    Text(stringResource(R.string.app_made, app.name), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    lucide("chevron-right")?.let { Icon(it, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline) }
  }
}
