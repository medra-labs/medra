package dev.medra.app.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.AppEntry
import dev.medra.app.settings.HomeSettings
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.fields.SearchMorph
import dev.medra.app.ui.render.lucide

/** What the drawer can do with an app. */
class DrawerActions(
  val onOpen: (AppEntry) -> Unit,
  val onAddToHome: (AppEntry) -> Unit,
  val onRemoveFromHome: (AppEntry) -> Unit,
  val onInfo: (AppEntry) -> Unit,
  val onUninstall: (AppEntry) -> Unit,
  val isOnHome: (String) -> Boolean,
)

/**
 * Every app that can be opened, in alphabetical order, with a search that grows out of its icon. Touching and holding an app
 * offers to add it to the home (or take it off), see its page in the system, or uninstall it. It closes with back, with a tap
 * on the strip above it, or by pulling the list down while it is at its top (or the handle at the head of it).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppDrawer(
  apps: List<AppEntry>,
  settings: HomeSettings,
  actions: DrawerActions,
  onDismiss: () -> Unit,
  reveal: () -> Float,
  modifier: Modifier = Modifier,
) {
  var query by rememberSaveable { mutableStateOf("") }
  val shown = remember(apps, query) { filterApps(apps, query) }
  val dismiss by rememberUpdatedState(onDismiss)
  val limit = with(LocalDensity.current) { settings.drawerDismissDp.dp.toPx() }
  var pulled by remember { mutableFloatStateOf(0f) }
  val pull = remember(limit) {
    object : NestedScrollConnection {
      override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (available.y < 0f) pulled = 0f
        return Offset.Zero
      }

      // What the list could not take of a downward pull, because it is at its top, adds up toward closing.
      override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && available.y > 0f) {
          pulled += available.y
          if (pulled > limit) { pulled = 0f; dismiss() }
        }
        return Offset.Zero
      }
    }
  }
  val title = stringResource(R.string.all_apps)
  Column(Modifier.fillMaxSize().graphicsLayer { alpha = reveal() }.padding(horizontal = 20.dp).semantics { contentDescription = title }.then(modifier)) {
    val colors = MaterialTheme.colorScheme
    Box(
      Modifier.fillMaxWidth().height(32.dp).draggable(
        rememberDraggableState { delta -> pulled += delta; if (pulled > limit) { pulled = 0f; dismiss() } },
        Orientation.Vertical,
        onDragStopped = { pulled = 0f },
      ),
      contentAlignment = Alignment.Center,
    ) { Box(Modifier.size(width = 36.dp, height = 4.dp).background(colors.onSurfaceVariant.copy(alpha = 0.45f), RoundedCornerShape(2.dp))) }
    SearchMorph(query, { query = it }, Modifier.fillMaxWidth().padding(bottom = 8.dp))
    if (shown.isEmpty()) {
      Text(stringResource(R.string.no_apps_match), Modifier.padding(top = 24.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
    LazyVerticalGrid(
      columns = GridCells.Fixed(settings.appColumns.coerceAtLeast(1)),
      verticalArrangement = Arrangement.spacedBy(12.dp),
      modifier = Modifier.fillMaxSize().nestedScroll(pull),
    ) {
      items(shown, key = { it.packageName }) { DrawerIcon(it, settings, actions, onDismiss) }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerIcon(app: AppEntry, settings: HomeSettings, actions: DrawerActions, onDismiss: () -> Unit) {
  var menu by remember { mutableStateOf(false) }
  val onHome = actions.isOnHome(app.packageName)
  val opens = stringResource(R.string.open_app, app.label)
  val more = stringResource(R.string.edit_home)
  Box {
    Column(
      Modifier.fillMaxWidth().combinedClickable(onClickLabel = opens, onClick = { actions.onOpen(app) }, onLongClickLabel = more, onLongClick = { menu = true }).padding(vertical = 4.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      AppIconImage(app, Modifier, settings.iconSizeDp.dp)
      FadingText(app.label, Modifier.padding(top = 6.dp), MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
    }
    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
      if (onHome) MenuRow("circle-minus", stringResource(R.string.remove_from_home)) { menu = false; actions.onRemoveFromHome(app) }
      else MenuRow("plus", stringResource(R.string.add_to_home)) { menu = false; actions.onAddToHome(app); onDismiss() }
      MenuRow("info", stringResource(R.string.app_info)) { menu = false; actions.onInfo(app) }
      MenuRow("trash-2", stringResource(R.string.uninstall)) { menu = false; actions.onUninstall(app) }
    }
  }
}

@Composable
private fun MenuRow(icon: String, label: String, onClick: () -> Unit) {
  DropdownMenuItem(
    text = { Text(label, style = MaterialTheme.typography.bodyMedium) },
    onClick = onClick,
    leadingIcon = { lucide(icon)?.let { Icon(it, null, Modifier.size(18.dp)) } },
  )
}
