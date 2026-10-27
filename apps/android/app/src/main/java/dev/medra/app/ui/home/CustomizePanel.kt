package dev.medra.app.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.AppEntry
import dev.medra.app.data.AppHue
import dev.medra.app.data.MiniFace
import dev.medra.app.ui.apps.MiniAppIcon
import dev.medra.app.settings.HomeSettings
import dev.medra.app.settings.ThemeMode
import dev.medra.app.theme.GroundDark
import dev.medra.app.theme.GroundLight
import dev.medra.app.theme.InkDark
import dev.medra.app.theme.InkLight
import dev.medra.app.theme.LocalTheme
import dev.medra.app.theme.RaisedDark
import dev.medra.app.theme.RaisedLight
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.tweenOrSnap
import dev.medra.app.ui.render.lucide

/** The parts of Customize, one at a time so the panel stays small and most of the home shows above it. */
enum class CustomizeTab { Wallpaper, Icons, Theme }

/**
 * Customize, as a compact panel at the bottom of the home with no scrim: every choice is applied to the real home at once,
 * and the home stays in sight above the panel (as iOS 18 does), so the person sees what each one does. Each choice shows
 * what it is: the wallpapers as small pictures of themselves, the icon styles drawn with two of the person's own apps, light
 * and dark as small homes. Hecho, Back, Home or a tap on the home above close it.
 */
@Composable
internal fun CustomizePanel(
  visible: Boolean,
  look: HomeLook,
  settings: HomeSettings,
  samples: List<AppEntry>,
  tab: CustomizeTab,
  /** Two of the person's Medra apps, to draw the app icon looks with; Medra's own two stand in when there are none. */
  minis: List<MiniFace> = emptyList(),
  onTab: (CustomizeTab) -> Unit,
  onLook: (HomeLook) -> Unit,
  onLookPreview: (HomeLook) -> Unit,
  onPickPhoto: () -> Unit,
  onSettings: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
  /** The tabs it shows: Wallpapers opens it with the wallpaper alone, the home's Settings with the icons and the theme. */
  tabs: List<CustomizeTab> = CustomizeTab.entries,
  title: String? = null,
  /** Whether "Show dock" heads it (the home's Settings). */
  showDockSwitch: Boolean = false,
) {
  val motion = LocalMotion.current
  AnimatedVisibility(
    visible = visible,
    modifier = modifier,
    enter = slideInVertically(motion.tweenOrSnap(motion.openMillis, easing = MedraEase)) { it } + fadeIn(motion.tweenOrSnap(motion.openMillis, easing = MedraEase)),
    exit = slideOutVertically(motion.tweenOrSnap(motion.closeMillis, easing = MedraEase)) { it } + fadeOut(motion.tweenOrSnap(motion.closeMillis, easing = MedraEase)),
  ) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(28.dp)
    val title = title ?: stringResource(R.string.customize)
    val shownTab = if (tab in tabs) tab else tabs.first()
    Column(
      Modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp).fillMaxWidth()
        .clip(shape).background(colors.surfaceContainer).border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), shape)
        // Taps on the panel stay in it and do not reach the home under it.
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
        .semantics { paneTitle = title; isTraversalGroup = true }
        .padding(top = 6.dp, bottom = 12.dp)
        .animateContentSize(motion.tweenOrSnap(motion.openMillis, easing = MedraEase)),
    ) {
      Header(title, onSettings, onDismiss)
      if (showDockSwitch) {
        Box(Modifier.padding(horizontal = 20.dp).testTag("dock-switch")) {
          ToggleRow(stringResource(R.string.show_dock), look.dock) { onLook(look.copy(dock = it)) }
        }
      }
      if (tabs.size > 1) Tabs(shownTab, tabs, onTab, Modifier.padding(horizontal = 16.dp))
      // Every tab is measured and the panel takes the tallest, so changing tab never moves its top over the home.
      val contents = mapOf<CustomizeTab, @Composable () -> Unit>(
        CustomizeTab.Wallpaper to { Column { WallpaperChoices(look, settings, onLook, onLookPreview, onPickPhoto) } },
        CustomizeTab.Icons to { Column { IconChoices(look, settings.tints, samples, onLook); AppIconChoices(look, minis, onLook) } },
        CustomizeTab.Theme to { Column { ThemeChoices() } },
      )
      TallestOf(tabs.indexOf(shownTab), tabs.map { contents.getValue(it) })
    }
  }
}

/**
 * Shows the [shown]th of [contents] at the height of the tallest of them. The others are measured and not placed, so they
 * neither draw nor take touches, and TalkBack does not reach them.
 */
@Composable
internal fun TallestOf(shown: Int, contents: List<@Composable () -> Unit>, modifier: Modifier = Modifier) {
  Layout(contents, modifier) { groups, constraints ->
    val loose = constraints.copy(minHeight = 0)
    val placed = groups.map { group -> group.map { it.measure(loose) } }
    val height = placed.maxOfOrNull { group -> group.maxOfOrNull { it.height } ?: 0 } ?: 0
    val width = placed.getOrNull(shown)?.maxOfOrNull { it.width } ?: constraints.minWidth
    layout(width.coerceAtLeast(constraints.minWidth), height.coerceIn(constraints.minHeight, constraints.maxHeight)) {
      placed.getOrNull(shown)?.forEach { it.place(0, 0) }
    }
  }
}

@Composable
private fun Header(title: String, onSettings: () -> Unit, onDismiss: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
    val settingsLabel = stringResource(R.string.medra_settings)
    Box(Modifier.size(48.dp).pressTone(CircleShape, onClick = onSettings).semantics { contentDescription = settingsLabel }, contentAlignment = Alignment.Center) {
      lucide("settings")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
    }
    // Closing is the one strong tone of the panel, so it is never in doubt how to leave.
    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
      Text(
        stringResource(R.string.done),
        Modifier.clip(CircleShape).background(colors.primary).pressTone(CircleShape, onClick = onDismiss).padding(horizontal = 18.dp, vertical = 9.dp),
        style = MaterialTheme.typography.labelLarge,
        color = colors.onPrimary,
      )
    }
  }
}

@Composable
private fun Tabs(tab: CustomizeTab, tabs: List<CustomizeTab>, onTab: (CustomizeTab) -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  Row(
    modifier.padding(top = 4.dp).fillMaxWidth().background(colors.onSurface.copy(alpha = 0.06f), RoundedCornerShape(16.dp)).padding(4.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    tabs.forEach { t ->
      val chosen = t == tab
      val shape = RoundedCornerShape(12.dp)
      Box(
        Modifier.weight(1f).heightIn(min = 40.dp).clip(shape)
          .background(if (chosen) colors.onSurface.copy(alpha = 0.12f) else Color.Transparent, shape)
          .pressTone(shape, role = Role.Tab) { onTab(t) }.semantics { selected = chosen },
        contentAlignment = Alignment.Center,
      ) {
        Text(
          stringResource(tabName(t)),
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium),
          color = if (chosen) colors.onSurface else colors.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )
      }
    }
  }
}

private fun tabName(tab: CustomizeTab): Int = when (tab) {
  CustomizeTab.Wallpaper -> R.string.customize_wallpaper
  CustomizeTab.Icons -> R.string.customize_icons
  CustomizeTab.Theme -> R.string.customize_theme_tab
}

/** A choice drawn as a small picture of itself with its name under it. Chosen is a tone round the picture, not a ring. */
@Composable
private fun PictureChoice(label: String, description: String, chosen: Boolean, width: Dp, onClick: () -> Unit, picture: @Composable () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(18.dp)
  Column(
    Modifier.width(width).clip(shape).pressTone(shape, role = Role.RadioButton, onClick = onClick)
      .semantics(mergeDescendants = true) { contentDescription = description; selected = chosen; role = Role.RadioButton },
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Box(Modifier.background(if (chosen) colors.onSurface.copy(alpha = 0.16f) else Color.Transparent, shape).padding(4.dp)) { picture() }
    Text(
      label,
      Modifier.padding(top = 4.dp, bottom = 2.dp),
      style = MaterialTheme.typography.labelSmall.copy(fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal),
      color = if (chosen) colors.onSurface else colors.onSurfaceVariant,
      textAlign = TextAlign.Center,
      maxLines = 2,
      minLines = 2,
    )
  }
}

@Composable
private fun WallpaperChoices(look: HomeLook, settings: HomeSettings, onLook: (HomeLook) -> Unit, onLookPreview: (HomeLook) -> Unit, onPickPhoto: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val dark = LocalTheme.current.dark
  val language = LocalConfiguration.current.locales[0].language
  val presets = settings.wallpapers.presets
  val chosenIndex = when (look.wallpaper) {
    Wallpaper.Plain -> 0
    Wallpaper.Drawn -> 1 + presets.indexOfFirst { it.id == look.preset }.coerceAtLeast(0)
    Wallpaper.Photo -> presets.size + 1
  }
  val list = rememberLazyListState(initialFirstVisibleItemIndex = (chosenIndex - 1).coerceAtLeast(0))
  val swatch = Modifier.size(56.dp, 96.dp).clip(RoundedCornerShape(14.dp)).border(1.dp, colors.onSurface.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
  val plain = stringResource(R.string.wallpaper_plain)
  val photo = stringResource(R.string.wallpaper_photo)
  LazyRow(
    Modifier.fillMaxWidth().padding(top = 12.dp),
    state = list,
    contentPadding = PaddingValues(horizontal = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    item(key = "plain", contentType = "swatch") {
      PictureChoice(plain, stringResource(R.string.wallpaper_choice, plain), look.wallpaper == Wallpaper.Plain, 72.dp, { onLook(look.copy(wallpaper = Wallpaper.Plain)) }) {
        Box(swatch.background(colors.background))
      }
    }
    items(presets, key = { "p-" + it.id }, contentType = { "swatch" }) { preset ->
      val name = preset.name(language)
      PictureChoice(name, stringResource(R.string.wallpaper_choice, name), look.wallpaper == Wallpaper.Drawn && look.preset == preset.id, 72.dp, { onLook(look.copy(wallpaper = Wallpaper.Drawn, preset = preset.id)) }) {
        ShaderWallpaper(preset, dark, settings.wallpapers, moving = false, lowRes = false, modifier = swatch)
      }
    }
    item(key = "photo", contentType = "swatch") {
      PictureChoice(photo, stringResource(R.string.wallpaper_choice, photo), look.wallpaper == Wallpaper.Photo, 72.dp, { if (look.photo == null) onPickPhoto() else onLook(look.copy(wallpaper = Wallpaper.Photo)) }) {
        val thumb = rememberWallpaper(look.photo, sample = 8)
        Box(swatch.background(colors.onSurface.copy(alpha = 0.06f)), contentAlignment = Alignment.Center) {
          if (thumb != null) Image(thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
          else lucide("image-plus")?.let { Icon(it, null, Modifier.size(22.dp), tint = colors.onSurfaceVariant) }
        }
      }
    }
  }
  when (look.wallpaper) {
    Wallpaper.Drawn -> Column(Modifier.padding(horizontal = 20.dp)) {
      FadeSlider(stringResource(R.string.wallpaper_dim), look.veil, 0f..0.7f, key = look.preset, onPreview = { onLookPreview(look.copy(veil = it)) }) { onLook(look.copy(veil = it)) }
      if (!LocalMotion.current.reduced) ToggleRow(stringResource(R.string.wallpaper_motion), look.drift) { onLook(look.copy(drift = it)) }
    }
    Wallpaper.Photo -> Column(Modifier.padding(horizontal = 20.dp)) {
      FadeSlider(stringResource(R.string.wallpaper_dim), look.dim, 0f..0.8f, key = look.photo, onPreview = { onLookPreview(look.copy(dim = it)) }) { onLook(look.copy(dim = it)) }
      Text(
        stringResource(R.string.wallpaper_change_photo),
        Modifier.clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), onClick = onPickPhoto).padding(horizontal = 4.dp, vertical = 12.dp),
        style = MaterialTheme.typography.labelLarge,
      )
    }
    Wallpaper.Plain -> Unit
  }
}

/**
 * A tray with a fill and one plain thumb. The home follows the thumb while it moves; the look is kept when it is let go.
 * Elsewhere ("Lo que sé de ti") the same slider stands under its own title: [labelShown] false keeps [label] for the
 * screen reader only.
 */
@Composable
internal fun FadeSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, key: Any?, onPreview: (Float) -> Unit, labelShown: Boolean = true, onDone: (Float) -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    if (labelShown) Text(label, style = MaterialTheme.typography.bodyMedium)
    var v by remember(key) { mutableFloatStateOf(value) }
    val thumbPx = with(LocalDensity.current) { 28.dp.toPx() }
    val fill = colors.onSurface.copy(alpha = 0.35f)
    val knob = colors.onSurface
    var width by remember { mutableIntStateOf(0) }
    val span = (range.endInclusive - range.start).coerceAtLeast(0.0001f)
    fun at(x: Float): Float = range.start + span * ((x - thumbPx / 2f) / (width - thumbPx).coerceAtLeast(1f)).coerceIn(0f, 1f)
    Box(
      Modifier.weight(1f).height(28.dp).clip(CircleShape).background(colors.onSurface.copy(alpha = 0.10f))
        .onSizeChanged { width = it.width }
        .semantics {
          contentDescription = label
          progressBarRangeInfo = ProgressBarRangeInfo(v, range)
          setProgress { target -> v = target.coerceIn(range); onDone(v); true }
        }
        .pointerInput(range) { detectTapGestures { v = at(it.x); onDone(v) } }
        .pointerInput(range) {
          detectHorizontalDragGestures(onDragEnd = { onDone(v) }, onDragCancel = { onDone(v) }) { change, _ ->
            v = at(change.position.x)
            onPreview(v)
            change.consume()
          }
        }
        .drawBehind {
          val h = size.height
          val f = ((v - range.start) / span).coerceIn(0f, 1f)
          val x = thumbPx / 2f + f * (size.width - thumbPx)
          // A tray with a fill that reaches the thumb, and one plain thumb: no halo, no outline.
          drawRoundRect(fill, Offset.Zero, Size(x + thumbPx / 2f, h), CornerRadius(h / 2f))
          drawCircle(knob, thumbPx / 2f - 3.dp.toPx(), Offset(x, h / 2f))
        },
    )  }
}

@Composable
private fun IconChoices(look: HomeLook, tints: List<Long?>, samples: List<AppEntry>, onLook: (HomeLook) -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
    IconStyle.entries.forEach { style ->
      val name = stringResource(styleName(style))
      PictureChoice(name, stringResource(R.string.icon_style_choice, name), look.iconStyle == style, 80.dp, { onLook(look.copy(iconStyle = style)) }) {
        Row(Modifier.height(56.dp).padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
          if (samples.isEmpty()) lucide("layout-grid")?.let { Icon(it, null, Modifier.size(28.dp), tint = colors.onSurfaceVariant) }
          samples.take(2).forEach { AppIconImage(it, Modifier, 28.dp, style, look.tint) }
        }
      }
    }
  }
  if (look.iconStyle == IconStyle.Tinted) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
      tints.forEach { t ->
        val chosen = look.tint == t
        val name = if (t == null) stringResource(R.string.tint_neutral) else stringResource(R.string.tint_colour, String.format("#%06X", (t and 0xFFFFFF)))
        Box(
          Modifier.weight(1f).height(48.dp).pressTone(CircleShape, role = Role.RadioButton) { onLook(look.copy(tint = t)) }.semantics { contentDescription = name; selected = chosen },
          contentAlignment = Alignment.Center,
        ) {
          Box(Modifier.size(40.dp).background(if (chosen) colors.onSurface.copy(alpha = 0.16f) else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
            Box(Modifier.size(26.dp).background(tintColor(t), CircleShape))
          }
        }
      }
    }
  }
  Column(Modifier.padding(horizontal = 20.dp)) {
    ToggleRow(stringResource(R.string.customize_large_icons), look.largeIcons) { onLook(look.copy(largeIcons = it)) }
    ToggleRow(stringResource(R.string.customize_labels), look.labels && !look.largeIcons, enabled = !look.largeIcons) { onLook(look.copy(labels = it)) }
  }
}

/**
 * The look of Medra's own apps' icons (docs/DECISIONS.md): a neutral circle, white on the app's colour, or its colour on a
 * soft tint, each drawn with two of the person's apps. It applies on the home, in the drawer and in each app's header.
 */
@Composable
private fun AppIconChoices(look: HomeLook, minis: List<MiniFace>, onLook: (HomeLook) -> Unit) {
  val shown = minis.take(2).ifEmpty { STAND_IN_MINIS }
  Text(stringResource(R.string.app_icons_label), Modifier.padding(start = 20.dp, top = 12.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
  Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp).testTag("app-icon-looks"), horizontalArrangement = Arrangement.SpaceEvenly) {
    AppIconLook.entries.forEach { each ->
      val name = stringResource(appIconLookName(each))
      PictureChoice(name, stringResource(R.string.app_icons_choice, name), look.appIcons == each, 96.dp, { onLook(look.copy(appIcons = each)) }) {
        Row(Modifier.height(56.dp).padding(horizontal = 6.dp).testTag("app-icon-look-${each.name.lowercase()}"), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
          shown.forEach { MiniAppIcon(it.icon, 36.dp, hue = it.hue, look = each) }
        }
      }
    }
  }
}

/** What stands in for the person's apps when they have none yet: water and the gym, in two of Medra's colours. */
private val STAND_IN_MINIS = listOf(
  MiniFace("water", "glass-water", hue = AppHue(0xFF4A9BD1, 0xFF6DB3E3)),
  MiniFace("gym", "dumbbell", hue = AppHue(0xFFD98A52, 0xFFEBA274)),
)

internal fun appIconLookName(look: AppIconLook): Int = when (look) {
  AppIconLook.Neutral -> R.string.app_icons_neutral
  AppIconLook.Tile -> R.string.app_icons_tile
  AppIconLook.Tint -> R.string.app_icons_tint
}

/** Two of the person's Medra apps on the home, to draw the app icon looks with. */
internal fun miniSamples(model: HomeModel): List<MiniFace> =
  (model.dock() + model.layout.placed().mapNotNull { model.entries[it] }).mapNotNull { it.mini }.distinctBy { it.app }.take(2)

private fun styleName(style: IconStyle): Int = when (style) {
  IconStyle.Default -> R.string.icon_style_default
  IconStyle.Dark -> R.string.icon_style_dark
  IconStyle.Tinted -> R.string.icon_style_tinted
  IconStyle.Clear -> R.string.icon_style_clear
}

/** Light or dark for the whole app (ThemeStore), as small homes: the phone's choice is half of each. */
@Composable
private fun ThemeChoices() {
  val theme = LocalTheme.current
  Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
    ThemeMode.entries.forEach { mode ->
      val name = stringResource(themeName(mode))
      PictureChoice(name, stringResource(R.string.theme_choice, name), theme.mode == mode, 96.dp, { theme.choose(mode) }) {
        Row(Modifier.size(80.dp, 96.dp).clip(RoundedCornerShape(14.dp)).border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f), RoundedCornerShape(14.dp))) {
          when (mode) {
            ThemeMode.System -> { MiniHome(false, Modifier.weight(1f)); MiniHome(true, Modifier.weight(1f)) }
            ThemeMode.Light -> MiniHome(false, Modifier.weight(1f))
            ThemeMode.Dark -> MiniHome(true, Modifier.weight(1f))
          }
        }
      }
    }
  }
}

/** A home in a few strokes: the ground, a line of text, the ask bar and a row of icons, in light or dark tones. */
@Composable
private fun MiniHome(dark: Boolean, modifier: Modifier) {
  val ground = if (dark) GroundDark else GroundLight
  val ink = if (dark) InkDark else InkLight
  val raised = if (dark) RaisedDark else RaisedLight
  Column(modifier.fillMaxHeight().background(ground).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Box(Modifier.width(28.dp).height(5.dp).background(ink.copy(alpha = 0.8f), CircleShape))
    Box(Modifier.fillMaxWidth().height(10.dp).background(raised, CircleShape))
    Box(Modifier.weight(1f))
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      repeat(3) { Box(Modifier.size(8.dp).background(ink.copy(alpha = 0.35f), RoundedCornerShape(3.dp))) }
    }
  }
}

private fun themeName(mode: ThemeMode): Int = when (mode) {
  ThemeMode.System -> R.string.theme_system
  ThemeMode.Light -> R.string.theme_light
  ThemeMode.Dark -> R.string.theme_dark
}

/** Two of the person's own apps to draw the icon styles with: the dock's first, or else the first on the home. */
internal fun iconSamples(model: HomeModel): List<AppEntry> {
  val dock = model.dock().filter { it.mini == null }
  val rest = model.layout.placed().mapNotNull { model.entries[it] }.filter { it.mini == null && it !in dock }
  return (dock + rest).take(2)
}
