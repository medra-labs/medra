package dev.medra.app.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
 * The apps kept at the bottom of the screen, as on One UI: any app (installed or Medra's) or a folder of them. They step
 * aside, one after another, while the person talks to the assistant. [onAllApps], when there is one, adds the button that
 * opens the drawer as the last of the row (when Medra's own bar holds that button, the dock does not). Holding an item
 * shows its popup and, once the finger moves, drags it ([HomeDrags]): along the dock to reorder, or out onto a page.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Dock(
  items: List<HomeItem>,
  entries: Map<String, AppEntry>,
  open: Boolean,
  fold: State<Float>,
  settings: HomeSettings,
  modifier: Modifier = Modifier,
  drags: HomeDrags? = null,
  onOpen: (AppEntry) -> Unit = {},
  onOpenFolder: (String) -> Unit = {},
  /** Holding an item: its popup opens at its box. */
  onHold: (HomeItem, Rect) -> Unit = { _, _ -> },
  onAllApps: (() -> Unit)? = null,
  /** The home's look: the dock's icons take the same style as the pages'. */
  look: HomeLook = HomeLook(),
  /** Over a photo the dock sits on glass, as the blocks and the page dots do, so its icons stand out from the picture. */
  glass: PhotoGlass = PhotoGlass(),
) {
  val shown = items.filter { it !is HomeItem.App || it.id in entries }
  val extra = if (onAllApps != null) 1 else 0
  val size = settings.iconSizeDp.dp
  val slots = remember { HashMap<Int, Rect>() }
  DisposableEffect(drags) { onDispose { drags?.dockBox = Rect.Zero; drags?.dockSlots = emptyList() } }
  val dragged = drags?.outside?.takeIf { it.active && it.from == DragFrom.Dock }?.item?.id
  // The glass is drawn behind the row and folds with it; the icons keep their places with or without it.
  FoldingRow(
    count = shown.size + extra, open = open, fold = fold,
    modifier = modifier.photoGlass(glass, corner = 26.dp, insetX = 16.dp, insetY = 4.dp).padding(horizontal = 30.dp)
      .onGloballyPositioned { drags?.dockBox = if (open) it.boundsInRoot() else Rect.Zero },
  ) { i ->
    if (i < shown.size) {
      val item = shown[i]
      val entry = entries[item.id]
      val box = remember { RectBox() }
      val label = when (item) {
        is HomeItem.Folder -> item.name.ifBlank { stringResource(R.string.folder) }
        else -> entry?.label.orEmpty()
      }
      val menu = stringResource(R.string.app_menu, label)
      Box(
        Modifier.padding(vertical = 8.dp)
          .graphicsLayer { alpha = if (dragged == item.id) 0f else 1f }
          .onGloballyPositioned {
            box.rect = it.boundsInRoot()
            slots[i] = box.rect
            drags?.dockSlots = (0 until shown.size).mapNotNull { k -> slots[k] }
          }
          .combinedClickable(
            onClick = { if (item is HomeItem.Folder) onOpenFolder(item.id) else entry?.let(onOpen) },
            onLongClickLabel = menu,
            onLongClick = {
              onHold(item, box.rect)
              drags?.arm(item, entry, DragFrom.Dock)
            },
          )
          .semantics { contentDescription = label }
          .padding(4.dp),
      ) {
        when {
          item is HomeItem.Folder -> FolderFace(item, entries, size, look, labels = false, modifier = Modifier)
          entry != null -> AppIconImage(entry, Modifier, size, look.iconStyle, look.tint)
        }
      }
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
