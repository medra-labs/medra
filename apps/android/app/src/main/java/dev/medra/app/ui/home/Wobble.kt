package dev.medra.app.ui.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import dev.medra.app.settings.HomeSettings
import dev.medra.app.ui.motion.LocalMotion
import kotlin.math.PI
import kotlin.math.sin

/**
 * The slow tilt of the icons while the home is being edited, as a phase that goes round. It is null when the person is not
 * editing, asks for less motion or the setting is off: then the icons take a tone instead of moving. Read it where the icons
 * are drawn (in a graphics layer), never in composition, so the tilt costs no recomposition.
 */
@Composable
fun rememberWobble(settings: HomeSettings, editing: Boolean): State<Float>? {
  val motion = LocalMotion.current
  if (!editing || motion.reduced || settings.wobbleDegrees <= 0f) return null
  val transition = rememberInfiniteTransition(label = "wobble")
  return transition.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(settings.wobbleMillis.coerceAtLeast(1) * 2, easing = LinearEasing), RepeatMode.Restart), label = "wobble phase")
}

/** The tilt in degrees of the icon with this [seed] at [phase], so neighbours are not in step. */
fun wobbleAngle(phase: Float, seed: Int, degrees: Float): Float = sin(phase + (seed % 7) * 0.9f) * degrees

/** A number that stays the same for an app and tells its tilt apart from its neighbours'. */
fun wobbleSeed(id: String): Int = id.hashCode() and 0x7fffffff
