package dev.medra.app.ui.feedback

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.ui.motion.EaseSoft
import dev.medra.app.ui.motion.LocalMotion
import kotlinx.coroutines.delay

/** Where the band over a placeholder of [width] starts: it crosses from fully before the block to fully after it. */
internal fun skeletonBandStart(progress: Float, width: Float): Float = (-1f + 2f * progress.coerceIn(0f, 1f)) * width

/** Whether the placeholder is on screen: only for a first load that has lasted past the delay, so a short wait shows nothing. */
internal fun skeletonShows(loading: Boolean, waitedMillis: Long, delayMillis: Int): Boolean = loading && waitedMillis >= delayMillis

/** The last line of a paragraph of placeholders is shorter, as a paragraph ends (a single line is not). */
internal fun skeletonLineShare(line: Int, lines: Int): Float = if (lines > 1 && line == lines - 1) 0.6f else 1f

/**
 * A quiet placeholder for content that has not arrived yet, with the shape of what will come (elastic-ui's Skeleton):
 * a block a tone off the page and a faint band crossing it, which stops when motion is reduced. Its size is the
 * caller's; [circle] makes it round, for an avatar. Hidden from screen readers: the region that waits says so once
 * ([FirstLoad]).
 */
@Composable
fun Skeleton(modifier: Modifier = Modifier, circle: Boolean = false, shape: Shape = RoundedCornerShape(8.dp)) {
  val motion = LocalMotion.current
  val look = LocalFeedbackMotion.current
  val sweep = remember { Animatable(0f) }
  val moving = !motion.reduced && look.skeletonSweepMillis > 0
  LaunchedEffect(moving, look.skeletonSweepMillis) {
    if (!moving) return@LaunchedEffect
    while (true) {
      sweep.snapTo(0f)
      sweep.animateTo(1f, tween(look.skeletonSweepMillis, easing = EaseSoft))
    }
  }
  val colors = MaterialTheme.colorScheme
  val tone = colors.surface
  val band = colors.onBackground.copy(alpha = look.skeletonBand)
  Box(
    modifier
      .clearAndSetSemantics { }
      .clip(if (circle) CircleShape else shape)
      .drawWithContent {
        drawRect(tone)
        if (moving) {
          val start = skeletonBandStart(sweep.value, size.width)
          drawRect(Brush.horizontalGradient(listOf(Color.Transparent, band, Color.Transparent), startX = start, endX = start + size.width))
        }
        drawContent()
      },
  )
}

/** Lines of text still to come: [lines] placeholders, the last one shorter. */
@Composable
fun SkeletonText(modifier: Modifier = Modifier, lines: Int = 3) {
  val count = lines.coerceAtLeast(1)
  Column(modifier.clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
    repeat(count) { Skeleton(Modifier.fillMaxWidth(skeletonLineShare(it, count)).height(14.dp)) }
  }
}

/**
 * The region of a first load that has nothing to show yet. While [loading] it holds the [placeholder] (after the wait
 * under which a placeholder would only flash), saying once that it is busy; when the data arrives, [content] takes its
 * place. Not for a refresh (keep the old content) nor for an action in progress (that is a [StatusText]); never
 * together with a loading text. The placeholder should mirror the real layout so nothing jumps.
 */
@Composable
fun FirstLoad(loading: Boolean, placeholder: @Composable () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  val delayMillis = LocalFeedbackMotion.current.skeletonDelayMillis
  var waited by remember { mutableStateOf(0L) }
  LaunchedEffect(loading) {
    waited = 0L
    if (loading) {
      delay(delayMillis.toLong())
      waited = delayMillis.toLong()
    }
  }
  val busy = stringResource(R.string.loading)
  if (loading) {
    if (skeletonShows(true, waited, delayMillis)) Box(modifier.semantics { stateDescription = busy }) { placeholder() }
  } else content()
}
