package dev.medra.app.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.AppEntry
import dev.medra.app.data.MedraApp
import dev.medra.app.ui.actions.MedraSwitch
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.tweenOrSnap
import dev.medra.app.ui.render.lucide
import dev.medra.app.settings.ThemeMode
import dev.medra.app.theme.LocalTheme

/**
 * A panel that comes up from the bottom over the home, on a raised tone with a hairline, and goes back down on Medra's curve.
 * The dimmed strip above it, Back, and the close button put it away. With less motion it appears and goes at once.
 */
@Composable
internal fun HomeSheet(visible: Boolean, title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
  val motion = LocalMotion.current
  val shown by animateFloatAsState(if (visible) 1f else 0f, motion.tweenOrSnap(if (visible) motion.openMillis else motion.closeMillis, easing = MedraEase), label = "sheet")
  if (!visible && shown == 0f) return
  BackHandler(enabled = visible, onBack = onDismiss)
  val colors = MaterialTheme.colorScheme
  BoxWithConstraints(Modifier.fillMaxSize()) {
    Box(
      Modifier.fillMaxSize().graphicsLayer { alpha = shown }.background(Color.Black.copy(alpha = 0.22f))
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
    )
    val h = maxHeight
    Column(
      Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = h * 0.78f)
        .graphicsLayer { translationY = (1f - shown) * size.height }
        .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
        .background(colors.surfaceContainer)
        .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
        // Taps on the panel stay on the panel.
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
        .padding(top = 8.dp, bottom = 12.dp),
    ) {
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
) {
  HomeSheet(visible, stringResource(R.string.add_sheet_title), onDismiss) {
    LazyColumn(Modifier.fillMaxWidth()) {
      if (blocks.isNotEmpty()) {
        item(key = "t-blocks") { SectionTitle(stringResource(R.string.add_section_medra)) }
        items(blocks, key = { "b-" + it.name }) { kind -> SheetRow({ IconTone(blockIcon(kind)) }, stringResource(blockName(kind))) { onBlock(kind) } }
      }
      if (widgetOffers.isNotEmpty()) {
        item(key = "t-widgets") { SectionTitle(stringResource(R.string.add_section_widgets)) }
        items(widgetOffers, key = { "w-" + it.label }) { offer -> SheetRow({ IconTone(offer.icon) }, offer.label) { offer.onPick() } }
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

/**
 * Customize: light or dark for the whole app (as the phone, or always one), how the icons are drawn (as they come, dark, tinted with one colour, or clear glass), large icons without names,
 * whether names show, and the wallpaper (plain, a soft aurora in greys, or a photo, with how far it fades).
 */
@Composable
internal fun CustomizeSheet(
  visible: Boolean,
  look: HomeLook,
  tints: List<Long?>,
  onLook: (HomeLook) -> Unit,
  onPickPhoto: () -> Unit,
  onSettings: () -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  HomeSheet(visible, stringResource(R.string.customize), onDismiss) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      // Light or dark is the whole app's, not only the home's: it is kept apart from the home's look (ThemeStore).
      val theme = LocalTheme.current
      Text(stringResource(R.string.customize_theme), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ThemeMode.entries.forEach { mode ->
          Choice(themeName(mode), theme.mode == mode, Modifier.weight(1f)) { theme.choose(mode) }
        }
      }
      Text(stringResource(R.string.customize_icons), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconStyle.entries.forEach { style ->
          Choice(styleName(style), look.iconStyle == style, Modifier.weight(1f)) { onLook(look.copy(iconStyle = style)) }
        }
      }
      if (look.iconStyle == IconStyle.Tinted) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
          tints.forEach { t ->
            val chosen = look.tint == t
            val name = if (t == null) stringResource(R.string.tint_neutral) else stringResource(R.string.tint_colour, String.format("#%06X", (t and 0xFFFFFF)))
            // Chosen is a tone round the swatch, not a ring of colour.
            Box(
              Modifier.size(48.dp).background(if (chosen) colors.onSurface.copy(alpha = 0.12f) else Color.Transparent, CircleShape)
                .pressTone(CircleShape) { onLook(look.copy(tint = t)) }.semantics { contentDescription = name; selected = chosen },
              contentAlignment = Alignment.Center,
            ) { Box(Modifier.size(28.dp).background(tintColor(t), CircleShape)) }
          }
        }
      }
      ToggleRow(stringResource(R.string.customize_large_icons), look.largeIcons) { onLook(look.copy(largeIcons = it)) }
      ToggleRow(stringResource(R.string.customize_labels), look.labels && !look.largeIcons, enabled = !look.largeIcons) { onLook(look.copy(labels = it)) }
      Text(stringResource(R.string.customize_wallpaper), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Choice(stringResource(R.string.wallpaper_plain), look.wallpaper == Wallpaper.Plain, Modifier.weight(1f)) { onLook(look.copy(wallpaper = Wallpaper.Plain)) }
        Choice(stringResource(R.string.wallpaper_aurora), look.wallpaper == Wallpaper.Aurora, Modifier.weight(1f)) { onLook(look.copy(wallpaper = Wallpaper.Aurora)) }
        Choice(stringResource(R.string.wallpaper_photo), look.wallpaper == Wallpaper.Photo, Modifier.weight(1f)) {
          if (look.photo == null) onPickPhoto() else onLook(look.copy(wallpaper = Wallpaper.Photo))
        }
      }
      if (look.wallpaper == Wallpaper.Photo) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(stringResource(R.string.wallpaper_dim), style = MaterialTheme.typography.bodyMedium)
          // A tray with a fill and one plain thumb.
          var dim by remember(look.photo) { mutableStateOf(look.dim) }
          Slider(
            value = dim,
            onValueChange = { dim = it },
            onValueChangeFinished = { onLook(look.copy(dim = dim)) },
            valueRange = 0f..0.8f,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = colors.onSurface, activeTrackColor = colors.onSurface, inactiveTrackColor = colors.surfaceVariant, activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
          )
        }
        Text(
          stringResource(R.string.wallpaper_change_photo),
          Modifier.clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), onClick = onPickPhoto).padding(horizontal = 8.dp, vertical = 10.dp),
          style = MaterialTheme.typography.labelLarge,
        )
      }
      Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), onClick = onSettings).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        lucide("settings")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
        Text(stringResource(R.string.medra_settings), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        lucide("chevron-right")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
      }
    }
  }
}

@Composable
private fun themeName(mode: ThemeMode): String = stringResource(
  when (mode) {
    ThemeMode.System -> R.string.theme_system
    ThemeMode.Light -> R.string.theme_light
    ThemeMode.Dark -> R.string.theme_dark
  },
)

@Composable
private fun styleName(style: IconStyle): String = stringResource(
  when (style) {
    IconStyle.Default -> R.string.icon_style_default
    IconStyle.Dark -> R.string.icon_style_dark
    IconStyle.Tinted -> R.string.icon_style_tinted
    IconStyle.Clear -> R.string.icon_style_clear
  },
)

/** One of a few choices side by side: the chosen one takes the fill tone, the others sit on the surface tone. */
@Composable
private fun Choice(label: String, chosen: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(16.dp)
  Box(
    modifier.heightIn(min = 48.dp).clip(shape).background(if (chosen) colors.onSurface else colors.surfaceVariant, shape)
      .pressTone(shape, role = Role.RadioButton, onClick = onClick).semantics { selected = chosen }.padding(horizontal = 6.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(label, style = MaterialTheme.typography.labelLarge, color = if (chosen) colors.surface else colors.onSurface, textAlign = TextAlign.Center, maxLines = 1)
  }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.5f))
    MedraSwitch(checked, onChange, enabled = enabled, label = null, modifier = Modifier.semantics { contentDescription = label })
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
