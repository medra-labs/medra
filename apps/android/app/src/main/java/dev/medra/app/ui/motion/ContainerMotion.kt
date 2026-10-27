package dev.medra.app.ui.motion

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.settings.MotionSettings

/**
 * What the containers of elastic-ui add to [MotionSettings]: a box that becomes a panel (the chat out of the ask bar, a
 * menu out of its button), a page change, a disclosure and a toast. The values are the library's own (tokens.css and
 * utils/motion.ts); the opening and closing times of the shapes still come from MotionSettings, so one setting changes
 * all of them.
 */
data class ContainerMotion(
  /** Content comes into focus as a wave: each block takes this long, and the next starts [waveStepMillis] later. */
  val waveItemMillis: Int = 450,
  val waveStepMillis: Int = 40,
  /** Past this many blocks the rest start together, so a long list does not drag its wave out. */
  val waveCap: Int = 8,
  /** Content that leaves fades at once over this long, before or while its box folds back. */
  val contentOutMillis: Int = 150,
  /** The label of a button that becomes a panel blurs out at once, and comes back as the box lands on it. */
  val labelOutMillis: Int = 100,
  val labelBackMillis: Int = 300,
  val labelBackDelayMillis: Int = 180,
  /** Between two pages only the content changes: the old one fades out, then the new one in. */
  val pageOutMillis: Int = 100,
  val pageInMillis: Int = 200,
  /** A disclosure grows from its header to its content, and its content comes in once the height has nearly arrived. */
  val disclosureOpenMillis: Int = 450,
  val disclosureCloseMillis: Int = 300,
  val disclosureContentOutMillis: Int = 150,
  /** The content waits this long after the height starts, the library's default hold for a wave. */
  val disclosureContentDelayMillis: Int = 120,
  /** A menu or popover: it opens a little faster than a panel (it grows a short way), folds like the rest. */
  val popoverOpenMillis: Int = 350,
  val popoverCloseMillis: Int = 300,
  /** Its content starts to arrive this long after the shape starts. */
  val popoverContentDelayMillis: Int = 100,
  /** The item that was picked stays marked this long before the menu folds, so the choice registers. */
  val popoverPickHoldMillis: Int = 80,
  /** The hairline under a held header eases in over this long once the page has moved. */
  val stickyLineMillis: Int = 300,
  /** The room kept from the screen's edge. */
  val popoverMargin: Dp = 16.dp,
  /** A menu held open at a thing (an app's icon): how wide it is and the room between it and the thing. */
  val anchoredMenuWidth: Dp = 232.dp,
  val anchoredMenuGap: Dp = 6.dp,
  /** How wide each of the buttons under a held menu's rows is (an icon with its name under it), so the menu grows to hold them. */
  val anchoredButtonWidth: Dp = 70.dp,
  /** A toast arrives from past the edge: this share of its own height away. */
  val toastTravel: Float = 1.2f,
  /** The label of the chat's bar fades out over the first part of the opening, as the box leaves it. */
  val barLabelShare: Float = 0.2f,
)

val LocalContainerMotion = staticCompositionLocalOf { ContainerMotion() }

/** How long a wave of [count] blocks takes from the first one starting to the last one done. */
fun ContainerMotion.waveTotalMillis(count: Int): Int =
  waveItemMillis + waveStepMillis * (count.coerceIn(1, waveCap + 1) - 1)

/**
 * How much of block [index] shows [elapsed] milliseconds into a wave (blur-in): an even fade on the soft curve, each block
 * [ContainerMotion.waveStepMillis] behind the one before. On a touch screen the blur is left out, as in the library.
 */
fun ContainerMotion.waveAlpha(elapsed: Float, index: Int): Float {
  val start = waveStepMillis * index.coerceIn(0, waveCap)
  return EaseSoft.transform(((elapsed - start) / waveItemMillis).coerceIn(0f, 1f))
}

/** The share of the opening a label that waits is out for: 0 at the start, 1 once [share] of the opening has passed. */
fun fadeOverShare(progress: Float, share: Float): Float = if (share <= 0f) 1f else (progress / share).coerceIn(0f, 1f)

/** Which edge of a popover's trigger the panel lines up with, and the side it opens to. */
enum class PopoverAlign { Start, End }

/**
 * Where a panel of [width] by [height] sits for a trigger at [anchor] in a window of [window] size. It lines up with the
 * trigger's [align] edge and opens downwards from the trigger's top, then keeps [margin] from the window's sides, and opens
 * upwards (from the trigger's bottom) when there is not room below and there is more above. A panel taller than both is cut
 * to the room below, so it never leaves the window.
 */
fun popoverPlacement(anchor: Rect, width: Float, height: Float, window: Rect, margin: Float, align: PopoverAlign): Rect {
  val wanted = if (align == PopoverAlign.Start) anchor.left else anchor.right - width
  val left = wanted.coerceIn(window.left + margin, (window.right - margin - width).coerceAtLeast(window.left + margin))
  val below = window.bottom - margin - anchor.top
  val above = anchor.bottom - margin - window.top
  val up = height > below && above > below
  val room = if (up) above else below
  val h = height.coerceAtMost(room.coerceAtLeast(0f))
  val top = if (up) anchor.bottom - h else anchor.top
  return Rect(left, top, left + width, top + h)
}

/**
 * Where a menu of [width] by [height] sits for a thing at [anchor] in [window]: centred under it, [gap] away, kept [margin]
 * from the sides; above it when there is not room below and there is more above. A menu taller than both is cut to the
 * larger room, so it never leaves the window.
 */
fun anchoredPlacement(anchor: Rect, width: Float, height: Float, window: Rect, margin: Float, gap: Float): Rect {
  val left = (anchor.center.x - width / 2).coerceIn(window.left + margin, (window.right - margin - width).coerceAtLeast(window.left + margin))
  val below = window.bottom - margin - (anchor.bottom + gap)
  val above = (anchor.top - gap) - (window.top + margin)
  val up = height > below && above > below
  val h = height.coerceAtMost((if (up) above else below).coerceAtLeast(0f))
  val top = if (up) anchor.top - gap - h else anchor.bottom + gap
  return Rect(left, top, left + width, top + h)
}
