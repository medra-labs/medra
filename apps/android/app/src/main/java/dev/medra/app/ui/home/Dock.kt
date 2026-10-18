package dev.medra.app.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.AppEntry
import dev.medra.app.settings.HomeSettings
import dev.medra.app.ui.motion.FoldingRow
import dev.medra.app.ui.motion.opensFrom
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide

/**
 * The apps kept at the bottom of the screen. They step aside, one after another, while the person talks to the assistant.
 * [onAllApps], when there is one, adds the button that opens the drawer as the last of the row (when Medra's own bar holds that
 * button, the dock does not). While the home is edited the icons tilt like the ones on the pages, and one can be chosen.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Dock(
  apps: List<AppEntry>,
  open: Boolean,
  fold: State<Float>,
  settings: HomeSettings,
  modifier: Modifier = Modifier,
  editing: Boolean = false,
  selected: String? = null,
  wobble: State<Float>? = null,
  onOpen: (AppEntry) -> Unit = {},
  onSelect: (String) -> Unit = {},
  onEdit: () -> Unit = {},
  onAllApps: (() -> Unit)? = null,
) {
  val extra = if (onAllApps != null) 1 else 0
  val size = settings.iconSizeDp.dp
  val tone = MaterialTheme.colorScheme.onSurface
  FoldingRow(count = apps.size + extra, open = open, fold = fold, modifier = modifier.padding(horizontal = 30.dp)) { i ->
    if (i < apps.size) {
      val app = apps[i]
      val seed = remember(app.packageName) { wobbleSeed(app.packageName) }
      val chosen = selected == app.packageName
      Box(
        Modifier.padding(vertical = 8.dp).graphicsLayer {
          val phase = wobble?.value
          rotationZ = if (phase != null) wobbleAngle(phase, seed, settings.wobbleDegrees) else 0f
        }
          .drawBehind { if (chosen) drawRoundRect(tone.copy(alpha = 0.12f), cornerRadius = CornerRadius(20.dp.toPx())) }
          .combinedClickable(
            onClick = { if (editing) onSelect(app.packageName) else onOpen(app) },
            onLongClick = onEdit,
          )
          .semantics { contentDescription = app.label }
          .padding(4.dp),
      ) { AppIconImage(app, Modifier, size) }
    } else {
      AllAppsButton(Modifier.padding(vertical = 8.dp).padding(4.dp), size, onAllApps!!)
    }
  }
}

/** The button that opens the drawer: a tone with the grid mark on it, and the drawer grows out of its box. */
@Composable
fun AllAppsButton(modifier: Modifier, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
  val label = stringResource(R.string.all_apps)
  val colors = MaterialTheme.colorScheme
  Box(
    modifier.size(size).opensFrom("drawer", size / 2).background(colors.surfaceVariant, CircleShape).pressTone(CircleShape, onClick = onClick).semantics { contentDescription = label },
    contentAlignment = Alignment.Center,
  ) {
    lucide("layout-grid")?.let { Icon(it, null, Modifier.size(size * 0.46f), tint = colors.onSurfaceVariant) }
  }
}
