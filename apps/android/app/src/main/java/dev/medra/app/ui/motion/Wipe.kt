package dev.medra.app.ui.motion

import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.delay

/**
 * Where the soft edge of a wipe is, as the two heights (start of the fade, end of it) of its gradient. Above the first
 * the content is whole and below the second it is not there. At zero nothing shows; at one the edge has left the bottom.
 */
internal fun wipeEdges(progress: Float, height: Float, edge: Float): Pair<Float, Float> {
  val front = progress.coerceIn(0f, 1f) * (height + edge)
  return (front - edge) to front
}

/** The blur left at [progress]: all of [max] at the start, none once the piece is in focus. */
internal fun blurLeft(progress: Float, max: Float): Float = max * (1f - progress.coerceIn(0f, 1f))

/** Blurring a layer needs Android 12. Below it the wipe does the whole job. */
internal fun canBlur(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk >= 31

/**
 * Spaces out what comes into focus one after another: each claim waits until [stepMillis] after the one before, and
 * pieces that arrive apart do not wait at all.
 */
class Stagger(private val stepMillis: Int) {
  private var next = Long.MIN_VALUE

  /** How long to wait from [now] before this piece starts. */
  fun claim(now: Long): Long {
    val at = maxOf(now, next)
    next = at + stepMillis
    return at - now
  }
}

/** Shows what is behind it through a soft top-to-bottom edge that moves down as [progress] goes from 0 to 1, with a blur that clears on the way. */
fun Modifier.wipeReveal(progress: () -> Float, edge: Dp, blur: Dp, blurred: Boolean = canBlur()): Modifier =
  graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
    val radius = blurLeft(progress(), blur.toPx())
    if (blurred && radius > 0.5f) renderEffect = BlurEffect(radius, radius, TileMode.Decal)
  }.drawWithContent {
    drawContent()
    val (from, to) = wipeEdges(progress(), size.height, edge.toPx())
    drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = from, endY = to), blendMode = BlendMode.DstIn)
  }

/**
 * Brings [content] into focus: after the turn [stagger] gives it, its edge wipes down. With [animate] off, or when the
 * person asks for less motion, it is simply there, which is also how a piece that was already on screen stays.
 */
@Composable
fun WipeIn(animate: Boolean, stagger: Stagger?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  val motion = LocalMotion.current
  val look = LocalConversationMotion.current
  val play = animate && !motion.reduced
  val progress = remember { Animatable(if (play) 0f else 1f) }
  LaunchedEffect(Unit) {
    if (!play) return@LaunchedEffect
    stagger?.let { delay(it.claim(SystemClock.uptimeMillis())) }
    progress.animateTo(1f, motion.wipe())
  }
  // Once in focus the piece drops its layer, so what is on screen costs nothing.
  val done by remember { derivedStateOf { progress.value >= 1f } }
  Box(if (done) modifier else modifier.wipeReveal({ progress.value }, look.wipeEdge, look.blurRadius)) { content() }
}
