package dev.medra.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import dev.medra.app.ui.feedback.LocalFeedbackMotion
import dev.medra.app.ui.feedback.auroraFalloff
import dev.medra.app.ui.feedback.auroraGroundFactor
import dev.medra.app.ui.feedback.auroraLights
import dev.medra.app.ui.feedback.auroraPalette
import dev.medra.app.ui.feedback.drift
import dev.medra.app.ui.feedback.easedPace
import dev.medra.app.ui.feedback.lightPose
import dev.medra.app.ui.motion.EaseGlide
import dev.medra.app.ui.motion.LocalMotion

/**
 * A soft violet light behind its content, only while an agent works (elastic-ui's Aurora, in the one colour Medra gives
 * to agents). Four lights rest where the reference puts them and drift out and back, each on a period of its own, under
 * a wash of the same colour so no plain ground shows between them. [level] is how bright it is and [pace] how fast the
 * lights drift: zero holds them still, so at rest it costs no frame, and a change of pace is eased, never a jump.
 * [spread] draws the lights in (below 1, while thinking) or lets them out (above 1, while answering), and [sink] lets a
 * light that stays after the work lower itself; both settle on the same long gentle curve as the light coming and going.
 * [driftMillis] is how long the first light takes to go and come back at full pace, and [fadeMillis] how long the light
 * takes to come or go. The lights are radial gradients, not blurred layers, so nothing is blurred on every frame.
 */
@Composable
fun Aurora(
  level: Float,
  pace: Float,
  driftMillis: Int,
  fadeMillis: Int,
  modifier: Modifier = Modifier,
  spread: Float = 1f,
  sink: Float = 0f,
  content: @Composable () -> Unit = {},
) {
  val motion = LocalMotion.current
  val look = LocalFeedbackMotion.current
  // With less motion asked for the lights never drift, and the light still comes and goes.
  val glide = tween<Float>(if (motion.reduced) 0 else fadeMillis, easing = EaseGlide)
  val shown by animateFloatAsState(level, glide, label = "aurora")
  val scale by animateFloatAsState(spread, glide, label = "aurora-spread")
  val lowered by animateFloatAsState(sink, glide, label = "aurora-sink")
  var clock by remember { mutableFloatStateOf(0f) }
  val drifting = !motion.reduced && driftMillis > 0 && level > 0f
  // The pace the lights have now, which only ever moves towards the one asked for.
  var rate by remember { mutableFloatStateOf(0f) }
  LaunchedEffect(drifting, driftMillis, pace) {
    if (!drifting) return@LaunchedEffect
    var last = withFrameNanos { it }
    while (true) {
      val now = withFrameNanos { it }
      val seconds = (now - last) / 1_000_000_000f
      rate = easedPace(rate, pace, seconds, look.auroraPaceEase)
      // The clock runs so that the first light goes out and back in [driftMillis] at full pace.
      clock += seconds * rate * (2f * auroraLights[0].period * 1000f / driftMillis)
      last = now
      // Held still, there is nothing to draw: stop asking for frames until the pace comes back.
      if (rate == 0f && pace == 0f) break
    }
  }
  val dark = isSystemInDarkTheme()
  val colors = auroraPalette(dark, look)
  val ground = auroraGroundFactor(dark, look) * look.auroraStrength
  Box(
    modifier.fillMaxSize().drawBehind {
      if (shown <= 0.01f) return@drawBehind
      // The wash: the four colours in one slanted gradient, so no plain ground shows anywhere between the lights.
      val wash = look.auroraWash * ground * shown
      drawRect(
        Brush.linearGradient(
          *colors.mapIndexed { i, c -> i / (colors.size - 1f) to c.copy(alpha = wash) }.toTypedArray(),
          start = Offset(size.width * 0.2f, 0f),
          end = Offset(size.width * 0.8f, size.height),
        ),
      )
      translate(top = lowered * size.height) {
        scale(scale, pivot = Offset(size.width / 2f, size.height / 2f)) {
          auroraLights.forEachIndexed { i, light ->
            val pose = lightPose(light, drift(clock, light.period), size.width, size.height)
            val centre = Offset(pose.x, pose.y)
            val reach = pose.radius * look.auroraReach
            val colour = colors[i % colors.size]
            val stops = auroraFalloff.map { (at, share) -> at to colour.copy(alpha = shown * ground * light.strength * share) }
            drawCircle(Brush.radialGradient(*stops.toTypedArray(), center = centre, radius = reach), reach, centre)
          }
        }
      }
    },
  ) { content() }
}
