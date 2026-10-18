package dev.medra.app.ui.actions

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.settings.ActionSettings
import dev.medra.app.ui.motion.ElasticEase
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.blurLeft
import dev.medra.app.ui.motion.canBlur
import dev.medra.app.ui.render.lucide

val LocalActionSettings = staticCompositionLocalOf { ActionSettings() }

/** The settings of the actions in force: the defaults, or none of the movement when the person asks for less. */
@Composable
fun actionSettings(): ActionSettings {
  val base = LocalActionSettings.current
  val reduced = LocalMotion.current.reduced
  return remember(base, reduced) { base.reducedIf(reduced) }
}

/**
 * One glyph of a button (its icon, the turning arc, the outcome) coming into its place or leaving it: opacity, scale from
 * half and a blur of [ActionSettings.blur] clearing, as one movement (the reference's `transition-[opacity,scale,filter]`).
 * [delayMillis] holds back only the way in, so the arc waits for the icon to be gone.
 */
@Composable
fun Modifier.glyphLayer(visible: Boolean, delayMillis: Int = 0): Modifier {
  val look = actionSettings()
  val shown by animateFloatAsState(if (visible) 1f else 0f, tween(look.glyphMillis, if (visible) delayMillis else 0, ElasticEase.InOut), label = "glyph")
  val blur = with(LocalDensity.current) { look.blur.toPx() }
  return graphicsLayer {
    alpha = shown
    val s = 0.5f + 0.5f * shown
    scaleX = s
    scaleY = s
    val r = blurLeft(shown, blur)
    if (canBlur() && r > 0.5f) renderEffect = BlurEffect(r, r, TileMode.Decal)
  }
}

/** A Lucide icon in the size of a button's glyph. */
@Composable
fun Glyph(name: String, color: Color, modifier: Modifier = Modifier, size: Dp = actionSettings().glyph) {
  lucide(name)?.let { Icon(it, null, modifier.size(size), tint = color) }
}

/**
 * The arc that turns while an action works: three quarters of a ring, one turn per [ActionSettings.spinnerTurnMillis].
 * Not running, it stops where it is rather than going back, so it does not jump while it fades out. Still when motion is
 * reduced.
 */
@Composable
fun ArcSpinner(running: Boolean, color: Color, modifier: Modifier = Modifier) {
  val look = actionSettings()
  val angle = remember { Animatable(0f) }
  LaunchedEffect(running, look.reduced) {
    if (!running || look.reduced) return@LaunchedEffect
    while (true) {
      angle.animateTo(angle.value + 360f, tween(look.spinnerTurnMillis, easing = LinearEasing))
      angle.snapTo(angle.value % 360f)
    }
  }
  Canvas(modifier) {
    // The reference draws it in a 24 box: a circle of radius 9, stroke 2.25, from the top three quarters round to the right.
    val unit = size.minDimension / 24f
    rotate(angle.value) {
      drawArc(
        color,
        startAngle = -90f,
        sweepAngle = -270f,
        useCenter = false,
        topLeft = Offset(3f * unit, 3f * unit),
        size = Size(18f * unit, 18f * unit),
        style = Stroke(2.25f * unit, cap = StrokeCap.Round),
      )
    }
  }
}

private val binBody = PathParser().parsePathString("M6 9v10a2 2 0 0 0 2 2h8a2 2 0 0 0 2-2V9").toPath()
private val binRim = PathParser().parsePathString("M4 7h16").toPath()
private val binHandle = PathParser().parsePathString("M9.5 7V5.5a1.5 1.5 0 0 1 1.5-1.5h2a1.5 1.5 0 0 1 1.5 1.5V7").toPath()

/**
 * A bin as an object with a lid (elastic-ui's BinIcon): [open], the lid and its handle lift and tip back on their left
 * hinge, as a bin about to take something, and settle again when it closes.
 */
@Composable
fun BinGlyph(open: Boolean, color: Color, modifier: Modifier = Modifier) {
  val look = actionSettings()
  val lid by animateFloatAsState(if (open) 1f else 0f, tween(look.pillMillis, easing = ElasticEase.Emphasized), label = "lid")
  Canvas(modifier) {
    val unit = size.minDimension / 24f
    val stroke = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    scale(unit, pivot = Offset.Zero) {
      drawPath(binBody, color, style = stroke)
      translate(1f * lid, -2f * lid) {
        rotate(-28f * lid, pivot = Offset(4f, 7f)) {
          drawPath(binRim, color, style = stroke)
          drawPath(binHandle, color, style = stroke)
        }
      }
    }
  }
}

/**
 * A short text that turns into another in place: the old words fade out as the new ones come in, on the motion's own
 * times, and the size goes straight to the new text's so whatever holds it (a button animating its width) is the only
 * thing that moves. Plain when the person asks for less motion.
 */
@Composable
fun <T> MorphText(value: T, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
  val motion = LocalMotion.current
  if (motion.reduced) {
    Box(modifier) { content(value) }
    return
  }
  AnimatedContent(
    value,
    modifier,
    transitionSpec = {
      (fadeIn(tween(motion.openMillis, motion.closeMillis / 2, MedraEase)) togetherWith fadeOut(tween(motion.closeMillis, easing = MedraEase))) using
        SizeTransform(clip = false) { _, _ -> snap() }
    },
    label = "morph-text",
  ) { content(it) }
}

/**
 * A card's details opening: the section grows to its height on the emphasized curve and the content comes into focus
 * once the height has nearly arrived (the reference's disclosure).
 */
@Composable
fun disclosureIn(): EnterTransition {
  val look = actionSettings()
  return expandVertically(tween(look.disclosureOpenMillis, easing = ElasticEase.Emphasized)) +
    fadeIn(tween(look.arriveMillis, look.disclosureOpenMillis / 2, ElasticEase.Soft))
}

/** And folding away: the content leaves at once and the section folds as it goes. */
@Composable
fun disclosureOut(): ExitTransition {
  val look = actionSettings()
  return shrinkVertically(tween(look.disclosureCloseMillis, easing = ElasticEase.Emphasized)) +
    fadeOut(tween(look.disclosureLeaveMillis, easing = LinearEasing))
}

/** The corner a button has when it is a square rather than a pill: the reference's `--radius-md`. */
val SquareCorner: Dp = 8.dp
