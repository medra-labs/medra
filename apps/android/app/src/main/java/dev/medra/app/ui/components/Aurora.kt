package dev.medra.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.withFrameNanos
import dev.medra.app.ui.motion.LocalMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** One light of the aurora: where it rests across and down the screen, how far it drifts and how long a lap takes (in turns of the clock). */
internal data class Light(val x: Float, val y: Float, val reach: Float, val period: Float, val offset: Float)

/** The periods share no factor, so the lights never line up into a visible loop. */
internal val auroraLights = listOf(Light(0.15f, 0.82f, 0.18f, 23f, 0f), Light(0.55f, 0.92f, 0.2f, 29f, 2.1f), Light(0.9f, 0.78f, 0.15f, 37f, 4.2f))

/** Where a light is at [clock] seconds of drift, as shares of the width and height. */
internal fun lightAt(light: Light, clock: Float): Pair<Float, Float> {
  val turn = (2 * PI * (clock / light.period) + light.offset).toFloat()
  return (light.x + light.reach * sin(turn)) to (light.y + light.reach * 0.5f * cos(turn))
}

/**
 * A soft violet light behind its content, only while an agent works (elastic-ui's Aurora, in the one colour Medra gives
 * to agents). [level] is how bright it is, and [pace] how fast its lights drift: zero holds them still, so at rest it
 * costs no frame. [driftMillis] is how long a lap takes at full pace and [fadeMillis] how long it takes to come or go.
 * The lights are radial gradients, not blurred layers, so nothing is blurred on every frame.
 */
@Composable
fun Aurora(level: Float, pace: Float, driftMillis: Int, fadeMillis: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit = {}) {
  val motion = LocalMotion.current
  // With less motion asked for the lights never drift, and the light still comes and goes.
  val shown by animateFloatAsState(level, tween(if (motion.reduced) 0 else fadeMillis), label = "aurora")
  var clock by remember { mutableFloatStateOf(0f) }
  val drifting = pace > 0f && !motion.reduced && driftMillis > 0 && level > 0f
  LaunchedEffect(drifting, pace) {
    if (!drifting) return@LaunchedEffect
    var last = withFrameNanos { it }
    while (true) {
      val now = withFrameNanos { it }
      // The clock runs so that the first light makes a lap in [driftMillis] at full pace.
      clock += (now - last) / 1_000_000_000f * pace * (auroraLights[0].period * 1000f / driftMillis)
      last = now
    }
  }
  val tint = MaterialTheme.colorScheme.secondary
  Box(
    modifier.fillMaxSize().drawBehind {
      if (shown <= 0.01f) return@drawBehind
      for ((i, light) in auroraLights.withIndex()) {
        val (x, y) = lightAt(light, clock)
        val centre = Offset(x * size.width, y * size.height)
        val radius = size.width * (0.75f - 0.1f * i)
        drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = shown * 0.55f), Color.Transparent), centre, radius), radius, centre)
      }
    },
  ) { content() }
}
