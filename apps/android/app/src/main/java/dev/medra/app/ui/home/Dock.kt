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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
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
 * button, the dock does not). Touching and holding an icon, or tapping it while the home is edited, opens its menu at it.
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
  wobble: State<Float>? = null,
  onOpen: (AppEntry) -> Unit = {},
  onMenu: (AppEntry, Rect) -> Unit = { _, _ -> },
  onAllApps: (() -> Unit)? = null,
  /** The home's look: the dock's icons take the same style as the pages'. */
  look: HomeLook = HomeLook(),
  /** Over a photo the dock sits on glass, as the blocks and the page dots do, so its icons stand out from the picture. */
  glass: PhotoGlass = PhotoGlass(),
) {
  val extra = if (onAllApps != null) 1 else 0
  val size = settings.iconSizeDp.dp
  val tone = MaterialTheme.colorScheme.onSurface
  // The glass is drawn behind the row and folds with it; the icons keep their places with or without it.
  FoldingRow(count = apps.size + extra, open = open, fold = fold, modifier = modifier.photoGlass(glass, corner = 26.dp, insetX = 16.dp, insetY = 4.dp).padding(horizontal = 30.dp)) { i ->
    if (i < apps.size) {
      val app = apps[i]
      val seed = remember(app.packageName) { wobbleSeed(app.packageName) }
      val box = remember { RectBox() }
      val menu = stringResource(R.string.app_menu, app.label)
      Box(
        Modifier.padding(vertical = 8.dp).graphicsLayer {
          val phase = wobble?.value
          rotationZ = if (phase != null) wobbleAngle(phase, seed, settings.wobbleDegrees) else 0f
        }
          .drawBehind { if (editing) drawRoundRect(tone.copy(alpha = settings.editToneAlpha), cornerRadius = CornerRadius(20.dp.toPx())) }
          .onGloballyPositioned { box.rect = it.boundsInRoot() }
          .combinedClickable(
            onClick = { if (editing) onMenu(app, box.rect) else onOpen(app) },
            onLongClickLabel = menu,
            onLongClick = { onMenu(app, box.rect) },
          )
          .semantics { contentDescription = app.label }
          .padding(4.dp),
      ) { AppIconImage(app, Modifier, size, look.iconStyle, look.tint) }
    } else {
      AllAppsButton(Modifier.padding(vertical = 8.dp).padding(4.dp), size, onAllApps!!, glass)
    }
  }
}

/** The button that opens the drawer: a tone with the grid mark on it, and the drawer grows out of its box. */
@Composable
fun AllAppsButton(modifier: Modifier, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit, glass: PhotoGlass = PhotoGlass()) {
  val label = stringResource(R.string.all_apps)
  val colors = MaterialTheme.colorScheme
  Box(
    modifier.size(size).opensFrom("drawer", size / 2).trayOrGlass(glass, colors.surfaceVariant, size / 2).pressTone(CircleShape, onClick = onClick).semantics { contentDescription = label },
    contentAlignment = Alignment.Center,
  ) {
    lucide("layout-grid")?.let { Icon(it, null, Modifier.size(size * 0.46f), tint = colors.onSurfaceVariant) }
  }
}
