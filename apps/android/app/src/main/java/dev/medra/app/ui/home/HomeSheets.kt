package dev.medra.app.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.AppEntry
import dev.medra.app.data.MedraApp
import dev.medra.app.ui.actions.MedraSwitch
import dev.medra.app.settings.PickerSettings
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.components.PickerSearch
import dev.medra.app.ui.components.PickerSearchField
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.tweenOrSnap
import dev.medra.app.ui.render.lucide
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState

/**
 * A panel that comes up from the bottom over everything, the home's dock and Medra's bar too, on a raised tone with a
 * hairline. It is the system's modal sheet, so it scrolls when its content is longer than the screen, keeps clear of the
 * system bars, and goes away with a drag down, Back, a tap above it or the close button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeSheet(visible: Boolean, title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
  if (!visible) return
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    shape = shape,
    containerColor = colors.surfaceContainer,
    scrimColor = Color.Black.copy(alpha = 0.22f),
    dragHandle = null,
  ) {
    Column(Modifier.fillMaxWidth().border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), shape).padding(top = 8.dp, bottom = 12.dp)) {
      Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        val close = stringResource(R.string.close)
        Box(Modifier.size(48.dp).pressTone(CircleShape, onClick = onDismiss).semantics { contentDescription = close }, contentAlignment = Alignment.Center) {
          lucide("x")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
        }
      }
      content()
    }
  }
}

/** A line of a sheet: an icon on a tone, a name, and what it does on a tap. */
@Composable
private fun SheetRow(icon: @Composable () -> Unit, title: String, subtitle: String? = null, onClick: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).pressTone(RoundedCornerShape(16.dp), onClick = onClick).padding(horizontal = 20.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    icon()
    Column(Modifier.weight(1f)) {
      FadingText(title, style = MaterialTheme.typography.bodyLarge)
      subtitle?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    lucide("plus")?.let { Icon(it, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}

@Composable
private fun IconTone(name: String, size: Dp = 40.dp) {
  val colors = MaterialTheme.colorScheme
  Box(Modifier.size(size).background(colors.surfaceVariant, RoundedCornerShape(size * 0.3f)), contentAlignment = Alignment.Center) {
    lucide(name)?.let { Icon(it, null, Modifier.size(size * 0.5f), tint = colors.onSurfaceVariant) }
  }
}

@Composable
private fun SectionTitle(text: String) {
  Text(text, Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * What can be put on the home from the edit mode, in one list: Medra's blocks that are not there, the widgets (Medra's own,
 * one for each of the person's apps, then the other apps'), the person's apps made by agents, and the installed apps.
 * Once there are [PickerSettings.addSearchFrom] or more, a search field over them finds any by name, with the rule every
 * searchable list uses (PickerSearch), and each section keeps only what matches.
 */
@Composable
internal fun AddSheet(
  visible: Boolean,
  blocks: List<BlockKind>,
  widgetOffers: List<WidgetOffer>,
  minis: List<MedraApp>,
  apps: List<AppEntry>,
  look: HomeLook,
  onBlock: (BlockKind) -> Unit,
  onMini: (MedraApp) -> Unit,
  onApp: (AppEntry) -> Unit,
  onDismiss: () -> Unit,
  pickerSettings: PickerSettings = PickerSettings(),
) {
  HomeSheet(visible, stringResource(R.string.add_sheet_title), onDismiss) {
    var query by rememberSaveable { mutableStateOf("") }
    val searchable = blocks.size + widgetOffers.size + minis.size + apps.size >= pickerSettings.addSearchFrom
    val blockNames = blocks.associateWith { stringResource(blockName(it)) }
    val blocks = PickerSearch.filterBy(query, blocks) { listOf(blockNames.getValue(it)) }
    val widgetOffers = PickerSearch.filterBy(query, widgetOffers) { listOf(it.label) }
    val minis = PickerSearch.filterBy(query, minis) { listOf(it.name) }
    val apps = PickerSearch.filterBy(query, apps) { listOf(it.label, it.packageName) }
    if (searchable) {
      PickerSearchField(query, { query = it }, stringResource(R.string.add_sheet_search), "add-sheet-search", Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    }
    if (searchable && blocks.isEmpty() && widgetOffers.isEmpty() && minis.isEmpty() && apps.isEmpty()) {
      Text(stringResource(R.string.picker_nothing, query.trim()), Modifier.padding(horizontal = 20.dp, vertical = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    LazyColumn(Modifier.fillMaxWidth()) {
      if (blocks.isNotEmpty()) {
        item(key = "t-blocks") { SectionTitle(stringResource(R.string.add_section_medra)) }
        items(blocks, key = { "b-" + it.name }) { kind -> SheetRow({ IconTone(blockIcon(kind)) }, blockNames.getValue(kind)) { onBlock(kind) } }
      }
      if (widgetOffers.isNotEmpty()) {
        item(key = "t-widgets") { SectionTitle(stringResource(R.string.add_section_widgets)) }
        items(widgetOffers, key = { "w-" + it.key }) { offer -> SheetRow({ IconTone(offer.icon) }, offer.label) { offer.onPick() } }
      }
      if (minis.isNotEmpty()) {
        item(key = "t-minis") { SectionTitle(stringResource(R.string.add_section_your_apps)) }
        items(minis, key = { "m-" + it.id }) { app -> SheetRow({ IconTone(app.icon) }, app.name) { onMini(app) } }
      }
      if (apps.isNotEmpty()) {
        item(key = "t-apps") { SectionTitle(stringResource(R.string.add_section_apps)) }
        items(apps, key = { "a-" + it.packageName }) { app -> SheetRow({ AppIconImage(app, Modifier, 40.dp, look.iconStyle, look.tint) }, app.label) { onApp(app) } }
      }
    }
  }
}

@Composable
internal fun ToggleRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
  // The whole row is the switch: a tap on its words turns it too, and TalkBack reads one control with its name.
  Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp)
      .toggleable(checked, enabled = enabled, role = Role.Switch, interactionSource = null, indication = null) { onChange(it) },
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.5f))
    MedraSwitch(checked, onChange, enabled = enabled, label = null, modifier = Modifier.clearAndSetSemantics {})
  }
}

/**
 * A folder opened over the home: its name, which can be changed in place, and its apps. A tap opens an app; under each app
 * two small actions take it out of the folder or off the home.
 */
@Composable
internal fun FolderPanel(
  folder: HomeItem.Folder?,
  entries: Map<String, AppEntry>,
  look: HomeLook,
  iconSize: Dp,
  onOpen: (AppEntry) -> Unit,
  onRename: (String) -> Unit,
  onTakeOut: (String) -> Unit,
  onRemove: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val motion = LocalMotion.current
  val shown by animateFloatAsState(if (folder != null) 1f else 0f, motion.tweenOrSnap(if (folder != null) motion.openMillis else motion.closeMillis, easing = MedraEase), label = "folder")
  // The last folder stays drawn while the panel folds away.
  var last by remember { mutableStateOf<HomeItem.Folder?>(null) }
  if (folder != null) last = folder
  val f = folder ?: last
  if (f == null || (folder == null && shown == 0f)) return
  BackHandler(enabled = folder != null, onBack = onDismiss)
  val colors = MaterialTheme.colorScheme
  Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Box(
      Modifier.fillMaxSize().graphicsLayer { alpha = shown }.background(Color.Black.copy(alpha = 0.22f))
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
    )
    Column(
      Modifier.padding(24.dp).fillMaxWidth().graphicsLayer { alpha = shown; scaleX = 0.92f + 0.08f * shown; scaleY = 0.92f + 0.08f * shown }
        .clip(RoundedCornerShape(32.dp)).background(colors.surfaceContainer).border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(32.dp))
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
        .padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      // The name is always the same field: it is never swapped for a text and back, so it keeps its state while it is typed in.
      var name by remember(f.key) { mutableStateOf(f.name) }
      val placeholder = stringResource(R.string.folder)
      val nameLabel = stringResource(R.string.folder_name)
      Box(Modifier.fillMaxWidth().background(colors.surfaceVariant, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp)) {
        if (name.isEmpty()) Text(placeholder, style = MaterialTheme.typography.titleMedium, color = colors.onSurfaceVariant)
        BasicTextField(
          value = name,
          onValueChange = { name = it; onRename(it) },
          singleLine = true,
          textStyle = MaterialTheme.typography.titleMedium.merge(TextStyle(color = colors.onSurface)),
          cursorBrush = SolidColor(colors.onSurface),
          modifier = Modifier.fillMaxWidth().semantics { contentDescription = nameLabel },
        )
      }
      val apps = f.apps.mapNotNull { entries[it.id] }
      apps.chunked(4).forEach { row ->
        Row(Modifier.fillMaxWidth()) {
          row.forEach { app -> FolderApp(app, look, iconSize, Modifier.weight(1f), onOpen = { onOpen(app) }, onTakeOut = { onTakeOut(app.packageName) }, onRemove = { onRemove(app.packageName) }) }
          repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
      }
    }
  }
}

@Composable
private fun FolderApp(app: AppEntry, look: HomeLook, iconSize: Dp, modifier: Modifier, onOpen: () -> Unit, onTakeOut: () -> Unit, onRemove: () -> Unit) {
  val takeOut = stringResource(R.string.take_out_of_folder)
  val remove = stringResource(R.string.remove_from_home)
  Column(
    modifier.clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), onClick = onOpen)
      .semantics(mergeDescendants = true) {
        contentDescription = app.label
        customActions = listOf(
          androidx.compose.ui.semantics.CustomAccessibilityAction(takeOut) { onTakeOut(); true },
          androidx.compose.ui.semantics.CustomAccessibilityAction(remove) { onRemove(); true },
        )
      }
      .padding(vertical = 6.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    AppIconImage(app, Modifier, iconSize, look.iconStyle, look.tint)
    if (look.labels && !look.largeIcons) FadingText(app.label, Modifier.padding(top = 4.dp).width(iconSize + 20.dp), MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
    // Two plain actions under each app: out of the folder, or off the home.
    Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
      SmallAction("arrow-up-from-line", takeOut, onTakeOut)
      SmallAction("circle-minus", remove, onRemove)
    }
  }
}

@Composable
private fun SmallAction(icon: String, label: String, onClick: () -> Unit) {
  Box(Modifier.size(36.dp).pressTone(CircleShape, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
    lucide(icon)?.let { Icon(it, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}
