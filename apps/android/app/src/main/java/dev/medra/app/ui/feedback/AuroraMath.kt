package dev.medra.app.ui.feedback

import androidx.compose.animation.core.CubicBezierEasing
import dev.medra.app.ui.chat.AuroraActivity
import kotlin.math.abs
import kotlin.math.pow

/**
 * One light of elastic-ui's Aurora: where its box rests as shares of the container (left, top, and its size as a share of
 * the width, square), how far it drifts as a share of its own size, how long one way takes in seconds at rest, and how
 * strong it is. A light [fromBottom] hangs from the bottom edge instead: its centre sits [top] of its own size below the
 * edge, whatever the height of the container.
 */
data class AuroraLight(val left: Float, val top: Float, val size: Float, val driftX: Float, val driftY: Float, val period: Float, val strength: Float, val fromBottom: Boolean = false)

/**
 * How an aurora is laid out: its lights, how strong the wash under them is (a share of their colour), and the height,
 * as a share, that drawing the lights in or spreading them out is centred on.
 */
data class AuroraLook(val lights: List<AuroraLight>, val wash: Float, val pivotY: Float)

/**
 * The four lights of the reference, where they rest and drift (top-left, top-right, left-middle, right-low). The periods
 * share no factor, so the four never line up into a visible loop.
 */
val referenceLights = listOf(
  AuroraLight(-0.15f, -0.15f, 0.80f, 0.12f, 0.10f, 23f, 0.70f),
  AuroraLight(0.45f, -0.05f, 0.75f, -0.14f, 0.12f, 29f, 0.70f),
  AuroraLight(-0.10f, 0.40f, 0.70f, 0.10f, -0.12f, 37f, 0.75f),
  AuroraLight(0.45f, 0.55f, 0.70f, -0.10f, -0.10f, 31f, 0.60f),
)

/** One wide light rising from the bottom edge, swaying slowly: the presence of an agent at the edge of the screen. */
val edgeLights = listOf(AuroraLight(-0.3f, 0.2f, 1.6f, 0.06f, -0.08f, 23f, 0.85f, fromBottom = true))

/** `--ease-in-out`, which the drift of the lights eases with. */
internal val EaseInOut = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

/** How far along its drift a light is at [clock] seconds: out and back (`alternate`), eased at both ends, from 0 to 1 and back. */
internal fun drift(clock: Float, period: Float): Float {
  val phase = (clock / period) % 2f
  val line = 1f - abs(phase - 1f)
  return EaseInOut.transform(line.coerceIn(0f, 1f))
}

/** Where a light is: its centre, in pixels of a container [width] by [height], and the radius its glow reaches. */
internal data class LightPose(val x: Float, val y: Float, val radius: Float)

/** A light's pose [drift] of the way along its drift: it grows 15% as it goes, as in `aurora-drift`. */
internal fun lightPose(light: AuroraLight, drift: Float, width: Float, height: Float, grow: Float = 0.15f): LightPose {
  val box = light.size * width
  return LightPose(
    x = light.left * width + box / 2f + light.driftX * box * drift,
    y = (if (light.fromBottom) height + light.top * box else light.top * height + box / 2f) + light.driftY * box * drift,
    radius = box / 2f * (1f + grow * drift),
  )
}

/** Thinking draws the lights in; answering spreads them a little; at rest they are where they began. */
internal fun auroraSpread(activity: AuroraActivity, look: FeedbackMotion): Float = when (activity) {
  AuroraActivity.Thinking -> look.auroraGather
  AuroraActivity.Answering -> look.auroraSpread
  AuroraActivity.Rest -> 1f
}

/** Once the conversation is at rest, a light that stays sinks (a share of the height); working, it is up. */
internal fun auroraSink(activity: AuroraActivity, look: FeedbackMotion): Float = if (activity == AuroraActivity.Rest) look.auroraSink else 0f

/**
 * The pace of the lights eased towards its target, a little every frame, so a change of activity reads as the lights
 * speeding up or slowing down and never as a jump. [seconds] is the frame's length; the share is per 60 Hz frame.
 */
internal fun easedPace(current: Float, target: Float, seconds: Float, share: Float): Float {
  val next = current + (target - current) * (1f - (1f - share).pow(seconds * 60f))
  return if (abs(target - next) < 0.01f) target else next
}

/**
 * The stops of one light's glow: opaque at its centre, falling by a smooth bell (never a straight line, whose rim reads
 * as an edge) to nothing at the radius. Each pair is the share of the radius and the share of the light's strength.
 */
internal val auroraFalloff: List<Pair<Float, Float>> = listOf(0f to 1f, 0.2f to 0.84f, 0.4f to 0.55f, 0.6f to 0.28f, 0.8f to 0.09f, 1f to 0f)

/** The palette for the ground it sits on, and how strong the lights are there. */
internal fun auroraPalette(dark: Boolean, look: FeedbackMotion) = if (dark) look.auroraColorsDark else look.auroraColorsLight
internal fun auroraGroundFactor(dark: Boolean, look: FeedbackMotion): Float = if (dark) 1f else look.auroraLightFactor
