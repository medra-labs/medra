package dev.medra.app.ui.motion

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import dev.medra.app.ui.render.lucide
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * A menu held open at a thing: [anchor] is the thing's box in the root's coordinates, [radius] its corners, in pixels.
 * [items] are rows (an app's shortcuts first, as on One UI), and [buttons] a row of icons with their names under them.
 */
data class HeldMenu(val anchor: Rect, val label: String, val items: List<MenuItem>, val radius: Float = 0f, val buttons: List<MenuItem> = emptyList())

/** Holding a menu row also does something (pinning an app's shortcut): after the system's long press time, without moving. */
internal fun Modifier.holdToo(onHold: () -> Unit): Modifier = pointerInput(onHold) {
  awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
      while (true) {
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
        if (!change.pressed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
      }
      true
    }
    if (ended == null) {
      onHold()
      // The rest of the touch is the hold's, so letting go does not also choose the row.
      while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        event.changes.forEach { it.consume() }
        if (event.changes.none { it.pressed }) break
      }
    }
  }
}

/** The one menu that can be open at a thing, shown by [AnchoredMenuLayer] over everything. */
@Stable
class HeldMenus {
  var current by mutableStateOf<HeldMenu?>(null)
    private set

  fun show(menu: HeldMenu) { current = menu }

  fun dismiss() { current = null }
}

val LocalHeldMenus = compositionLocalOf<HeldMenus?> { null }

/**
 * Draws the menu held open at a thing, the way a launcher does at an icon: the thing's own box grows into the panel next to
 * it (elastic-ui's PopoverMorph, on a raised tone with a hairline, no shadow) and the items come into focus one after the
 * other. A touch anywhere else, or Back, folds it back into the thing. Picking an item folds it and then does the item.
 * With less motion it appears and goes.
 */
@Composable
fun AnchoredMenuLayer(menus: HeldMenus, modifier: Modifier = Modifier) {
  val motion = LocalMotion.current
  val look = LocalContainerMotion.current
  val colors = MaterialTheme.colorScheme
  val density = LocalDensity.current
  val menu = menus.current
  var held by remember { mutableStateOf<HeldMenu?>(null) }
  if (menu != null) SideEffect { held = menu }
  val shape = remember { Animatable(0f) }
  val elapsed = remember { Animatable(0f) }
  val out = remember { Animatable(1f) }
  val count = (menu ?: held)?.let { it.items.size + if (it.buttons.isEmpty()) 0 else 1 } ?: 1
  LaunchedEffect(menu) {
    if (menu != null) {
      out.snapTo(1f)
      elapsed.snapTo(0f)
      shape.snapTo(0f)
      val total = look.waveTotalMillis(menu.items.size)
      coroutineScope {
        launch { shape.animateTo(1f, motion.tweenOrSnap(look.popoverOpenMillis, 0, EaseEmphasized)) }
        launch { elapsed.animateTo(total.toFloat(), motion.tweenOrSnap(total, look.popoverContentDelayMillis, LinearEasing)) }
      }
    } else if (shape.value > 0f) {
      coroutineScope {
        launch { out.animateTo(0f, motion.tweenOrSnap(look.contentOutMillis, 0, LinearEasing)) }
        launch { shape.animateTo(0f, motion.tweenOrSnap(look.popoverCloseMillis, 0, EaseEmphasized)) }
      }
      held = null
    }
  }
  BackHandler(enabled = menu != null) { menus.dismiss() }
  val morph = remember(look) { MorphState(shape.asState(), elapsed.asState(), out.asState(), look) }
  val shown = menu ?: held
  var origin by remember { mutableStateOf(Offset.Zero) }
  BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
    if (shown == null) return@BoxWithConstraints
    if (menu != null) {
      // Anything touched outside the menu folds it, and does nothing else.
      Box(Modifier.fillMaxSize().pointerInput(menus) { awaitEachGesture { awaitFirstDown(pass = PointerEventPass.Initial).consume(); menus.dismiss() } })
    }
    val anchor = shown.anchor.translate(-origin)
    var panel by remember { mutableStateOf(IntSize.Zero) }
    val margin = with(density) { look.popoverMargin.toPx() }
    val gap = with(density) { look.anchoredMenuGap.toPx() }
    // A row of buttons gives each its room, so a name such as "Información de la app" wraps under its icon and is never cut.
    val width = maxOf(look.anchoredMenuWidth, look.anchoredButtonWidth * shown.buttons.size + 8.dp)
      .coerceAtMost(with(density) { (constraints.maxWidth - 2 * look.popoverMargin.toPx()).toDp() })
    val widthPx = with(density) { width.toPx() }
    val window = Rect(0f, 0f, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
    val place = anchoredPlacement(anchor, widthPx, panel.height.toFloat(), window, margin, gap)
    val fill = colors.surfaceContainer
    val line = colors.outlineVariant
    val hairline = with(density) { 1.dp.toPx() }
    val endRadius = with(density) { 16.dp.toPx() }
    // The box travels from the thing to the panel: drawn over the whole layer so it can start outside the panel.
    Box(
      Modifier.fillMaxSize().drawBehind {
        if (panel == IntSize.Zero) return@drawBehind
        val p = shape.value
        val box = lerpRect(anchor, Rect(place.left, place.top, place.left + widthPx, place.top + panel.height), p)
        val radius = CornerRadius(lerpFloat(shown.radius, endRadius, p))
        drawRoundRect(fill.copy(alpha = fill.alpha * p), box.topLeft, box.size, radius)
        drawRoundRect(line.copy(alpha = line.alpha * p), box.topLeft + Offset(hairline / 2, hairline / 2), Size(box.width - hairline, box.height - hairline), radius, Stroke(hairline))
      },
    )
    Column(
      Modifier.offset { IntOffset(place.left.roundToInt(), place.top.roundToInt()) }.width(width).onSizeChanged { panel = it }
        .semantics { paneTitle = shown.label; contentDescription = shown.label }
        .padding(4.dp),
    ) {
      fun pick(item: MenuItem) {
        if (menus.current != null) {
          menus.dismiss()
          item.onSelect()
        }
      }
      shown.items.forEachIndexed { i, item ->
        val row = item.onHold?.let { hold -> item.copy(onHold = { menus.dismiss(); hold() }) } ?: item
        MenuRow(row, picked = false, modifier = Modifier.waveIn(morph, i.coerceAtMost(count))) { pick(item) }
      }
      if (shown.buttons.isNotEmpty()) {
        if (shown.items.isNotEmpty()) Box(Modifier.padding(horizontal = 8.dp, vertical = 4.dp).fillMaxWidth().height(1.dp).background(colors.outlineVariant))
        Row(Modifier.fillMaxWidth().waveIn(morph, shown.items.size.coerceAtMost(count))) {
          shown.buttons.forEach { item -> MenuButton(item, Modifier.weight(1f)) { pick(item) } }
        }
      }
    }
  }
}

/** One of a held menu's buttons: its icon over its name, the name on up to two lines, as One UI's popup does. */
@Composable
private fun MenuButton(item: MenuItem, modifier: Modifier, onPick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Column(
    modifier.heightIn(min = 64.dp).clip(RoundedCornerShape(12.dp))
      .pressTone(RoundedCornerShape(12.dp), enabled = item.enabled, role = Role.Button, onClick = onPick)
      .semantics(mergeDescendants = true) {}
      .then(item.tag?.let { Modifier.testTag(it) } ?: Modifier)
      .padding(horizontal = 2.dp, vertical = 8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    item.icon?.let { name -> lucide(name)?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurface) } }
    Text(item.label, style = MaterialTheme.typography.labelSmall, color = colors.onSurface, textAlign = TextAlign.Center, maxLines = 2)
  }
}
