package dev.medra.app.ui.home

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import dev.medra.app.R
import dev.medra.app.settings.WidgetSettings
import dev.medra.app.settings.WidgetSpan
import dev.medra.app.widgets.spanFor
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.components.PickerSearch
import dev.medra.app.ui.components.PickerSearchField
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import dev.medra.app.widgets.MedraWidgetHost

/** One widget the picker offers: its name, its size in cells, a picture of it when the app gives one, and what picking does. */
class PickerWidget(
  val key: String,
  val label: String,
  val columns: Int,
  val rows: Int,
  /** A Lucide icon drawn in place of a picture (Medra's own widgets and blocks). */
  val icon: String? = null,
  /** The app's own picture of the widget, read when it shows. */
  val preview: ((Context) -> Drawable?)? = null,
  val onPick: () -> Unit,
)

/** An app and its widgets, as one row of the picker that opens to them. [packageName] draws the app's icon; [icon] Medra's. */
class WidgetGroup(val key: String, val name: String, val widgets: List<PickerWidget>, val packageName: String? = null, val icon: String? = null)

/**
 * The widget picker, as One UI's: a search at the top, then a list of apps with how many widgets each has, Medra first; a
 * tap opens an app to its widgets, each drawn as its own picture with its size, and a tap on one puts it on the home. While
 * something is typed, every app that matches by its name or a widget's is open, with only what matches.
 */
@Composable
internal fun WidgetPicker(visible: Boolean, groups: List<WidgetGroup>, onDismiss: () -> Unit) {
  HomeSheet(visible, stringResource(R.string.widgets_title), onDismiss) {
    var query by rememberSaveable { mutableStateOf("") }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    PickerSearchField(query, { query = it }, stringResource(R.string.widgets_search), "widget-search", Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    val shown = remember(groups, query) { pickerGroups(groups, query) }
    if (shown.isEmpty()) {
      Text(stringResource(R.string.picker_nothing, query.trim()), Modifier.padding(horizontal = 20.dp, vertical = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    LazyColumn(Modifier.fillMaxWidth().testTag("widget-picker")) {
      items(shown, key = { it.key }) { group ->
        val expanded = query.isNotBlank() || open == group.key
        GroupRow(group, expanded) { open = if (open == group.key) null else group.key }
        if (expanded) {
          Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            group.widgets.forEach { WidgetCard(it) }
          }
        }
      }
    }
  }
}

/** The groups that match [query]: an app whose name matches keeps all its widgets, otherwise only the widgets that match. */
internal fun pickerGroups(groups: List<WidgetGroup>, query: String): List<WidgetGroup> {
  if (query.isBlank()) return groups.filter { it.widgets.isNotEmpty() }
  return groups.mapNotNull { g ->
    if (PickerSearch.rank(query, listOf(g.name)) != null) g
    else g.widgets.filter { PickerSearch.rank(query, listOf(it.label)) != null }.takeIf { it.isNotEmpty() }?.let { WidgetGroup(g.key, g.name, it, g.packageName, g.icon) }
  }
}

@Composable
private fun GroupRow(group: WidgetGroup, expanded: Boolean, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val count = pluralStringResource(R.plurals.widget_count, group.widgets.size, group.widgets.size)
  val state = stringResource(if (expanded) R.string.widget_group_open else R.string.widget_group_closed)
  Row(
    Modifier.fillMaxWidth().heightIn(min = 60.dp).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onClick)
      .semantics(mergeDescendants = true) { stateDescription = state }
      .padding(horizontal = 20.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    GroupIcon(group)
    Column(Modifier.weight(1f)) {
      FadingText(group.name, style = MaterialTheme.typography.bodyLarge)
      Text(count, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
    }
    lucide(if (expanded) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
  }
}

@Composable
private fun GroupIcon(group: WidgetGroup) {
  val colors = MaterialTheme.colorScheme
  val context = LocalContext.current
  val icon = remember(group.packageName) { group.packageName?.let { runCatching { context.packageManager.getApplicationIcon(it).toBitmap(96, 96).asImageBitmap() }.getOrNull() } }
  if (icon != null) Image(icon, null, Modifier.size(40.dp))
  else Box(Modifier.size(40.dp).background(colors.surfaceVariant, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
    lucide(group.icon ?: "layout-grid")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
  }
}

/** One widget: its picture on a tone, its name and its size under it. */
@Composable
private fun WidgetCard(widget: PickerWidget) {
  val colors = MaterialTheme.colorScheme
  val context = LocalContext.current
  val picture = remember(widget.key) { widget.preview?.let { runCatching { it(context)?.toBitmap(360, 360 * widget.rows / widget.columns.coerceAtLeast(1))?.asImageBitmap() }.getOrNull() } }
  val size = stringResource(R.string.widget_size, widget.columns, widget.rows)
  val add = stringResource(R.string.add_widget_named, widget.label)
  Column(
    Modifier.width(140.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = widget.onPick)
      .semantics(mergeDescendants = true) { contentDescription = add }.testTag("widget:" + widget.key).padding(6.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Box(Modifier.size(128.dp, 96.dp).background(colors.surfaceVariant, RoundedCornerShape(14.dp)).padding(8.dp), contentAlignment = Alignment.Center) {
      if (picture != null) Image(picture, null, Modifier.size(112.dp, 80.dp), contentScale = ContentScale.Fit)
      else lucide(widget.icon ?: "layout-grid")?.let { Icon(it, null, Modifier.size(28.dp), tint = colors.onSurfaceVariant) }
    }
    Text(widget.label, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 2)
    Text(size, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
  }
}

/**
 * The other apps' widgets, one group per app in the order of their names, as the system lists them to a launcher. Picking
 * one goes through [place], which binds it (the system asks the person the first time) and puts it on the home.
 */
internal fun otherWidgetGroups(context: Context, settings: WidgetSettings, columns: Int, rows: Int, place: (AppWidgetProviderInfo, WidgetSpan) -> Unit): List<WidgetGroup> {
  val dm = context.resources.displayMetrics
  val pm = context.packageManager
  return MedraWidgetHost.othersInstalled(context).groupBy { it.provider.packageName }.map { (pkg, infos) ->
    val name = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
    WidgetGroup("app:$pkg", name, infos.map { info ->
      val cellsW = if (android.os.Build.VERSION.SDK_INT >= 31) info.targetCellWidth else 0
      val cellsH = if (android.os.Build.VERSION.SDK_INT >= 31) info.targetCellHeight else 0
      val span = spanFor(cellsW, cellsH, info.minWidth / dm.density, info.minHeight / dm.density, settings, columns, rows)
      PickerWidget(info.provider.flattenToString(), info.loadLabel(pm), span.columns, span.rows, preview = { c -> info.loadPreviewImage(c, dm.densityDpi) ?: info.loadIcon(c, dm.densityDpi) }) { place(info, span) }
    }, packageName = pkg)
  }.sortedWith(compareBy(java.text.Collator.getInstance()) { it.name })
}

