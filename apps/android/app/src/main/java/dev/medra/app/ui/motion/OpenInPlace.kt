package dev.medra.app.ui.motion

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Where a piece sat when it was tapped, in the root's coordinates, and the radius of its corners. */
data class Origin(val key: String, val rect: Rect, val radius: Float)

/**
 * Remembers where the tappable pieces sit and which one was tapped last, so the page that opens knows what to grow
 * from and fold back into. A tap that nobody opens a page for goes stale and is ignored.
 */
class OpenOrigins {
  private val seen = HashMap<String, Origin>()
  private var tapped: String? = null
  private var tappedAt = 0L

  fun see(origin: Origin) { seen[origin.key] = origin }

  fun tap(key: String, now: Long = nowMillis()) {
    tapped = key
    tappedAt = now
  }

  /** The piece tapped no longer than [maxAge] ago, once: a page opened by anything else rises from the bottom. */
  fun takeTapped(maxAge: Long, now: Long = nowMillis()): Origin? {
    val origin = tapped?.takeIf { now - tappedAt <= maxAge }?.let { seen[it] }
    tapped = null
    return origin
  }

  /** Where the piece sits now, which can differ from where it was tapped if the page behind it moved. */
  fun live(key: String): Rect? = seen[key]?.rect
}

private fun nowMillis() = System.nanoTime() / 1_000_000

val LocalOrigins = compositionLocalOf<OpenOrigins?> { null }

@Composable
fun ProvideOrigins(origins: OpenOrigins, content: @Composable () -> Unit) = CompositionLocalProvider(LocalOrigins provides origins, content = content)

/** Marks a piece as one that can open a page: its place is kept under [key]. Outside a host that provides origins it does nothing. */
@Composable
fun Modifier.opensFrom(key: String, radius: Dp): Modifier {
  val origins = LocalOrigins.current ?: return this
  val px = with(LocalDensity.current) { radius.toPx() }
  return onGloballyPositioned { origins.see(Origin(key, Rect(it.positionInRoot(), Size(it.size.width.toFloat(), it.size.height.toFloat())), px)) }
}

/** Tells the host which piece was tapped, then goes: for a piece that has a page behind it. */
@Composable
fun goFrom(go: (Int) -> Unit): (String, Int) -> Unit {
  val origins = LocalOrigins.current
  return { key, to ->
    origins?.tap(key)
    go(to)
  }
}

/** The shape of the page while it grows: a rounded rectangle between the card and the full sheet. */
internal class GrowShape(private val rect: Rect, private val top: Float, private val bottom: Float) : Shape {
  override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
    Outline.Rounded(RoundRect(rect.left, rect.top, rect.right, rect.bottom, CornerRadius(top), CornerRadius(top), CornerRadius(bottom), CornerRadius(bottom)))
}

/**
 * A page that opens where its card sits. When a piece was just tapped the page grows from that piece's bounds and folds
 * back into them (elastic-ui's PageCard and Sheet: the shape on the emphasized curve, the content into focus from halfway on
 * the soft one and out at once, linear); when nothing was, it rises from the bottom like a sheet and sinks again. Either way the shape moves
 * first and [content] arrives after it, and on closing it leaves before the shape folds back. [content] gets how far
 * its reveal is and whether it is leaving, both read while drawing. With less motion all of it is instant.
 */
@Composable
fun <T : Any> OpenInPlace(
  value: T?,
  origins: OpenOrigins,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
  container: Color = MaterialTheme.colorScheme.background,
  content: @Composable (shown: T, reveal: () -> Float, leaving: () -> Boolean) -> Unit,
) {
  val motion = LocalMotion.current
  val look = LocalOpenMotion.current
  val shape = remember { Animatable(0f) }
  val reveal = remember { Animatable(0f) }
  var held by remember { mutableStateOf<T?>(null) }
  var from by remember { mutableStateOf<Origin?>(null) }
  val isOpen = value != null
  val open = rememberUpdatedState(isOpen)
  if (value != null) SideEffect { held = value }
  LaunchedEffect(isOpen) {
    val t = look.timeline(motion)
    if (isOpen) {
      if (shape.value == 0f) from = origins.takeTapped(look.originMaxAgeMillis)
      coroutineScope {
        launch { shape.animateTo(1f, tween(t.shapeOpen, easing = EaseEmphasized)) }
        launch { reveal.animateTo(1f, tween(t.contentOpen, t.contentDelay, EaseSoft)) }
      }
    } else if (shape.value > 0f) {
      reveal.animateTo(0f, tween(t.contentLeave, easing = LinearEasing))
      shape.animateTo(0f, tween(t.shapeFold, easing = EaseEmphasized))
      held = null
      from = null
    }
  }
  BackHandler(enabled = isOpen) { onDismiss() }

  val shown = value ?: held
  val drawn by remember { derivedStateOf { shape.value > 0f } }
  var layer by remember { mutableStateOf(Offset.Zero) }
  val density = LocalDensity.current
  val gap = with(density) { look.topGap.toPx() }
  val corner = with(density) { look.topCorner.toPx() }
  Box(modifier.fillMaxSize().onGloballyPositioned { layer = it.positionInRoot() }) {
    if (shown != null && (isOpen || drawn)) {
      Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = shape.value }.background(MaterialTheme.colorScheme.scrim.copy(alpha = look.scrim))
          .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
      )
      val origin = from
      Box(
        Modifier.fillMaxSize().graphicsLayer {
          val p = shape.value
          if (origin == null) translationY = riseOffset(p, size.height - gap)
          else {
            val start = (origins.live(origin.key) ?: origin.rect).translate(-layer)
            clip = true
            this.shape = GrowShape(lerpRect(start, sheetBounds(size.width, size.height, gap), p), lerpFloat(origin.radius, corner, p), lerpFloat(origin.radius, 0f, p))
          }
        }.then(if (origin != null) Modifier.background(container) else Modifier),
      ) {
        Box(Modifier.fillMaxSize().padding(top = look.topGap).then(if (origin == null) Modifier.background(container, RoundedCornerShape(topStart = look.topCorner, topEnd = look.topCorner)) else Modifier)) {
          content(shown, { reveal.value }, { !open.value })
        }
      }
    }
  }
}
