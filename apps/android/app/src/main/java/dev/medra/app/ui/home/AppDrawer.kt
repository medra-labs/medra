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
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.AppEntry
import dev.medra.app.settings.HomeSettings
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.fields.SearchMorph
import androidx.compose.ui.platform.testTag

/** What the drawer can do with an app: open it, or hold its menu open at its icon (whose box on screen is given). */
class DrawerActions(
  val onOpen: (AppEntry) -> Unit,
  val onMenu: (AppEntry, Rect) -> Unit,
  /** A conversation or an agent the search found under the apps, tapped. */
  val onFound: (PageItem) -> Unit = {},
)

/**
 * Every app that can be opened, in alphabetical order, with a search that grows out of its icon, on a sheet that comes up
 * from the bottom. Touching and holding an app opens its menu there: add it to the home or take it off, its page in the
 * system, uninstall. Pulling the head of the sheet down, or the list once it is at its top, brings the sheet down with the
 * finger; letting go settles it (see [DrawerSheetState]).
 */
@Composable
fun AppDrawer(
  apps: List<AppEntry>,
  settings: HomeSettings,
  actions: DrawerActions,
  sheet: DrawerSheetState,
  modifier: Modifier = Modifier,
  /** What the search finds besides apps (conversations and agents by name, [drawerFinds]); nothing while not searching. */
  finds: (String) -> List<PageSection> = { emptyList() },
) {
  var query by rememberSaveable { mutableStateOf("") }
  val shown = remember(apps, query) { filterApps(apps, query) }
  val found = finds(query)
  val pull = remember(sheet) {
    object : NestedScrollConnection {
      // While the sheet is pulled down, moving the finger back up raises the sheet before the list scrolls again.
      override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && sheet.dragging && available.y < 0f) {
          sheet.drag(available.y)
          return Offset(0f, available.y)
        }
        return Offset.Zero
      }

      // What the list could not take of a downward pull, because it is at its top, moves the sheet.
      override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && available.y > 0f) {
          sheet.drag(available.y)
          return Offset(0f, available.y)
        }
        return Offset.Zero
      }

      override suspend fun onPreFling(available: Velocity): Velocity {
        if (!sheet.dragging) return Velocity.Zero
        sheet.release(available.y)
        return available
      }
    }
  }
  val title = stringResource(R.string.all_apps)
  Column(Modifier.fillMaxSize().padding(horizontal = 20.dp).semantics { contentDescription = title }.then(modifier)) {
    val colors = MaterialTheme.colorScheme
    // The head of the sheet, with its handle, can always pull it down.
    Column(
      Modifier.fillMaxWidth().draggable(
        rememberDraggableState { delta -> sheet.drag(delta) },
        Orientation.Vertical,
        onDragStopped = { velocity -> sheet.release(velocity) },
      ),
    ) {
      Box(Modifier.fillMaxWidth().height(28.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(width = 36.dp, height = 4.dp).background(colors.onSurfaceVariant.copy(alpha = 0.45f), RoundedCornerShape(2.dp)))
      }
      SearchMorph(query, { query = it }, Modifier.padding(bottom = 8.dp), openRequest = sheet.searchRequest, onSubmit = {
        // Enter opens the first app found, as on any launcher.
        submitted(shown, query)?.let { actions.onOpen(it); true } ?: false
      })
    }
    if (shown.isEmpty() && found.isEmpty()) {
      Text(stringResource(R.string.no_apps_match), Modifier.padding(top = 24.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
    LazyVerticalGrid(
      columns = GridCells.Fixed(settings.appColumns.coerceAtLeast(1)),
      verticalArrangement = Arrangement.spacedBy(12.dp),
      modifier = Modifier.fillMaxSize().nestedScroll(pull),
    ) {
      items(shown, key = { it.packageName }) { DrawerIcon(it, settings, actions) }
      // Under the apps, a section for each other kind the search found, as a launcher's search lists contacts after apps.
      for (section in found) {
        item(key = "found-" + section.kind.key, span = { GridItemSpan(maxLineSpan) }) { DrawerFound(section, actions) }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerIcon(app: AppEntry, settings: HomeSettings, actions: DrawerActions) {
  val opens = stringResource(R.string.open_app, app.label)
  val more = stringResource(R.string.app_menu, app.label)
  val box = remember { RectBox() }
  Column(
    Modifier.fillMaxWidth().onGloballyPositioned { box.rect = it.boundsInRoot() }
      .combinedClickable(onClickLabel = opens, onClick = { actions.onOpen(app) }, onLongClickLabel = more, onLongClick = { actions.onMenu(app, box.rect) })
      .padding(vertical = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    AppIconImage(app, Modifier, settings.iconSizeDp.dp)
    FadingText(app.label, Modifier.padding(top = 6.dp), MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
  }
}

/** One kind the drawer's search found besides apps: its name, then one row per conversation or agent. */
@Composable
private fun DrawerFound(section: PageSection, actions: DrawerActions) {
  val colors = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth().padding(top = 12.dp).testTag("drawer-found-${section.kind.key}")) {
    Text(stringResource(kindName(section.kind)), Modifier.padding(start = 4.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
    // The same rows as the Medra page.
    for (item in section.items) PageRow(item) { actions.onFound(item) }
  }
}
