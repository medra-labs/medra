package dev.medra.app.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * An action in a menu: its words, an icon of the contract's set if it has one, and what choosing it does. [image] is a
 * picture in place of the icon (an app shortcut's own), and [onHold] what holding the row does (an app shortcut is pinned).
 */
data class MenuItem(
  val label: String,
  val icon: String? = null,
  val enabled: Boolean = true,
  val tag: String? = null,
  val image: androidx.compose.ui.graphics.ImageBitmap? = null,
  val onHold: (() -> Unit)? = null,
  val onSelect: () -> Unit,
)

/**
 * A button that becomes its menu (elastic-ui's PopoverMorph with `role="menu"`): the button's own box grows into the panel
 * and folds back into it, its edges travelling and never scaled, while the button's mark blurs out and the items come into
 * focus one after another from a moment in. Near the screen's edge the panel keeps the margin and opens upwards where there
 * is no room below. Choosing an item marks it for a moment, so the choice registers, and then the menu folds. A tap outside
 * or Back closes it. With less motion it just appears and goes.
 */
@Composable
fun PopoverMenu(
  label: String,
  items: List<MenuItem>,
  modifier: Modifier = Modifier,
  align: PopoverAlign = PopoverAlign.End,
  width: Dp = 240.dp,
  /** The trigger's own box: a round 48 dp button by default, or a pill that says what is chosen. */
  triggerModifier: Modifier = Modifier.size(48.dp),
  triggerShape: Shape = CircleShape,
  trigger: @Composable () -> Unit,
) {
  val motion = LocalMotion.current
  val look = LocalContainerMotion.current
  val colors = MaterialTheme.colorScheme
  val density = LocalDensity.current
  var open by rememberSaveable { mutableStateOf(false) }
  val shape = remember { Animatable(0f) }
  val elapsed = remember { Animatable(0f) }
  val out = remember { Animatable(1f) }
  val total = look.waveTotalMillis(items.size).toFloat()
  LaunchedEffect(open) {
    if (open) {
      out.snapTo(1f)
      elapsed.snapTo(0f)
      coroutineScope {
        launch { shape.animateTo(1f, motion.tweenOrSnap(look.popoverOpenMillis, 0, EaseEmphasized)) }
        launch { elapsed.animateTo(total, motion.tweenOrSnap(total.toInt(), look.popoverContentDelayMillis, LinearEasing)) }
      }
    } else if (shape.value > 0f) {
      coroutineScope {
        launch { out.animateTo(0f, motion.tweenOrSnap(look.contentOutMillis, 0, LinearEasing)) }
        launch { shape.animateTo(0f, motion.tweenOrSnap(look.popoverCloseMillis, 0, EaseEmphasized)) }
      }
    }
  }
  val morph = remember(look) { MorphState(shape.asState(), elapsed.asState(), out.asState(), look) }
  val shown by remember { derivedStateOf { open || shape.value > 0f } }
  var anchor by remember { mutableStateOf(Rect.Zero) }
  var panel by remember { mutableStateOf(IntSize.Zero) }
  var chosen by remember { mutableIntStateOf(-1) }
  val window = LocalWindowInfo.current.containerSize
  val margin = with(density) { look.popoverMargin.toPx() }
  fun place(anchorRect: Rect, size: IntSize) =
    popoverPlacement(anchorRect, size.width.toFloat(), size.height.toFloat(), Rect(0f, 0f, window.width.toFloat(), window.height.toFloat()), margin, align)

  Box(modifier) {
    Box(
      Modifier
        .then(triggerModifier)
        .onGloballyPositioned { anchor = it.boundsInWindow() }
        // The mark blurs out at once as the box opens, and comes back as it lands on it.
        .graphicsLayer { alpha = 1f - fadeOverShare(shape.value, look.labelOutMillis.toFloat() / look.popoverOpenMillis) }
        .clip(triggerShape)
        .pressTone(triggerShape, role = Role.Button) { open = !open; chosen = -1 }
        .semantics { contentDescription = label; stateDescription = if (open) "expanded" else "collapsed" },
      contentAlignment = Alignment.Center,
    ) { trigger() }

    if (shown) {
      val provider =
        remember(align, margin, window) {
          object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
              val r = popoverPlacement(
                Rect(anchorBounds.left.toFloat(), anchorBounds.top.toFloat(), anchorBounds.right.toFloat(), anchorBounds.bottom.toFloat()),
                popupContentSize.width.toFloat(), popupContentSize.height.toFloat(), Rect(0f, 0f, windowSize.width.toFloat(), windowSize.height.toFloat()), margin, align,
              )
              return IntOffset(r.left.roundToInt(), r.top.roundToInt())
            }
          }
        }
      Popup(popupPositionProvider = provider, onDismissRequest = { open = false }, properties = PopupProperties(focusable = open)) {
        val placed = place(anchor, panel)
        val from = anchor.translate(-Offset(placed.left, placed.top))
        val startRadius = minOf(from.width, from.height) / 2
        val endRadius = with(density) { 16.dp.toPx() }
        val fill = colors.surfaceContainer
        val line = colors.outlineVariant
        val hairline = with(density) { 1.dp.toPx() }
        Column(
          Modifier
            .width(width)
            .onSizeChanged { panel = it }
            .graphicsLayer {
              val p = shape.value
              clip = true
              val r = lerpFloat(startRadius, endRadius, p)
              this.shape = GrowShape(lerpRect(from, Rect(0f, 0f, size.width, size.height), p), r, r)
            }
            .drawBehind {
              // The panel's tone and edge come in as the box grows: a bare button at rest.
              val p = shape.value
              val box = lerpRect(from, Rect(0f, 0f, size.width, size.height), p)
              val radius = CornerRadius(lerpFloat(startRadius, endRadius, p))
              drawRoundRect(fill.copy(alpha = fill.alpha * p), box.topLeft, box.size, radius)
              drawRoundRect(line.copy(alpha = line.alpha * p), box.topLeft + Offset(hairline / 2, hairline / 2), Size(box.width - hairline, box.height - hairline), radius, Stroke(hairline))
            }
            .padding(4.dp),
        ) {
          items.forEachIndexed { i, item ->
            MenuRow(item, picked = chosen == i, modifier = Modifier.waveIn(morph, i)) {
              if (chosen == -1 && open) chosen = i
            }
          }
        }
        // Choosing marks the item for a moment, then the menu folds, and then what was chosen happens.
        LaunchedEffect(chosen) {
          if (chosen < 0) return@LaunchedEffect
          delay(if (motion.reduced) 0 else look.popoverPickHoldMillis.toLong())
          open = false
          items.getOrNull(chosen)?.onSelect()
        }
      }
    }
  }
}

@Composable
internal fun MenuRow(item: MenuItem, picked: Boolean, modifier: Modifier, onPick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val look = LocalOpenMotion.current
  Row(
    modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
      .drawWithContent {
        if (picked) drawRect(colors.onSurface, alpha = look.pressedTone)
        drawContent()
      }
      .then(item.onHold?.let { Modifier.holdToo(it) } ?: Modifier)
      .pressTone(RoundedCornerShape(12.dp), enabled = item.enabled, role = Role.Button, onClick = onPick)
      .padding(horizontal = 12.dp).then(item.tag?.let { Modifier.testTag(it) } ?: Modifier),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // An empty icon keeps its room, so a menu where one item is checked keeps its words in line.
    if (item.image != null) androidx.compose.foundation.Image(item.image, null, Modifier.size(24.dp))
    else item.icon?.let { name -> lucide(name)?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) } ?: Box(Modifier.size(18.dp)) }
    Text(item.label, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface, modifier = Modifier.alpha(if (item.enabled) 1f else 0.5f))
  }
}
