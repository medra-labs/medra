package dev.medra.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.contract.Piece
import dev.medra.app.data.MedraApp
import dev.medra.app.ui.apps.LocalOpenApp
import dev.medra.app.ui.apps.MiniAppIcon
import dev.medra.app.ui.apps.appOriginKey
import dev.medra.app.ui.motion.opensFrom
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide

/**
 * The person's apps as the screen around a piece knows them, so a [Piece.Shortcut] can be drawn with the app's icon and
 * name. Null while nobody has read them (outside a conversation): a shortcut then shows the name it was given.
 */
val LocalMedraApps = staticCompositionLocalOf<List<MedraApp>?> { null }

/** The app a shortcut names: by its id first, then by its name, ignoring case. Null when the person has no such app. */
internal fun shortcutTarget(name: String, apps: List<MedraApp>?): MedraApp? {
  val wanted = name.trim()
  if (apps == null || wanted.isEmpty()) return null
  return apps.firstOrNull { it.id == wanted } ?: apps.firstOrNull { it.name.equals(wanted, ignoreCase = true) || it.id.equals(wanted, ignoreCase = true) }
}

/**
 * One of the person's apps in a conversation or a screen: its icon, its name and one line of what it is, on a surface
 * tone like anything that can be tapped. A tap opens the app through the one way Medra opens its apps ([LocalOpenApp]),
 * growing out of the card.
 */
@Composable
fun AppCard(app: MedraApp, line: String, modifier: Modifier = Modifier) {
  val open = LocalOpenApp.current
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(22.dp)
  val label = stringResource(R.string.app_card_open, app.name)
  Row(
    modifier
      .fillMaxWidth()
      .heightIn(min = 64.dp)
      .opensFrom(appOriginKey(app.id), 22.dp)
      .clip(shape)
      .background(colors.surfaceVariant.copy(alpha = 0.6f), shape)
      .pressTone(shape) { open(app.id) }
      .semantics(mergeDescendants = true) { contentDescription = label }
      .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    MiniAppIcon(app.icon, 40.dp, paused = app.paused, tone = colors.surface)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(app.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
      if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    lucide("chevron-right")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.outline) }
  }
}

/**
 * A shortcut the model put in a screen. An app the person has is its card; one the screen does not know yet (no list was
 * read) is a card with the name it was given, which still opens it; one the person does not have is a quiet line.
 */
@Composable
fun ShortcutCard(piece: Piece.Shortcut, modifier: Modifier = Modifier) {
  val apps = LocalMedraApps.current
  val app = shortcutTarget(piece.app, apps) ?: if (apps == null) MedraApp(piece.app, piece.app, "layout-grid", "", "") else null
  if (app == null) {
    Text(piece.app, modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
    return
  }
  AppCard(app, piece.text?.takeIf { it.isNotBlank() } ?: app.templateName, modifier)
}
