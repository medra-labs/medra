package dev.medra.app.ui.agents

import dev.medra.app.data.Agent
import dev.medra.app.settings.AvatarDetail
import dev.medra.app.settings.AvatarPose
import dev.medra.app.settings.AvatarSettings
import dev.medra.app.settings.AvatarShape
import dev.medra.app.settings.AvatarState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** What makes one agent's avatar its own: its silhouette and tone, its detail, and where its loops start. */
data class AvatarLook(val shape: AvatarShape, val detail: AvatarDetail, val phase: Float)

/** FNV-1a over the id, so the same agent gets the same avatar on every phone and every run. */
internal fun stableHash(text: String): Long {
  var h = 0x811C9DC5L
  for (c in text) {
    h = h xor c.code.toLong()
    h = (h * 0x01000193L) and 0xFFFFFFFFL
  }
  return h
}

/** A number from 0 to 1 that depends only on [id] and [salt]. */
internal fun stableUnit(id: String, salt: String): Float = (stableHash("$id#$salt").toDouble() / 0xFFFFFFFFL.toDouble()).toFloat()

private fun ClosedFloatingPointRange<Float>.at(u: Float): Float = start + (endInclusive - start) * u

/**
 * The avatar of the agent [id] with [icon]. A hand-made variation and a known detail win; anything else comes from the id,
 * within the ranges of [settings], so an agent nobody drew still looks like one of the family and never changes.
 */
fun avatarLook(id: String, icon: String?, settings: AvatarSettings = AvatarSettings()): AvatarLook {
  val key = id.ifBlank { icon.orEmpty() }
  val shape = settings.shapes[id] ?: AvatarShape(
    hue = settings.hues.at(stableUnit(key, "hue")),
    light = settings.lights.at(stableUnit(key, "light")),
    roundness = settings.roundness.at(stableUnit(key, "n")),
    width = settings.widths.at(stableUnit(key, "w")),
    height = settings.heights.at(stableUnit(key, "h")),
    lean = settings.leans.at(stableUnit(key, "lean")),
  )
  val detail = settings.details[id] ?: icon?.let { settings.details[it] }
    ?: settings.pickable.takeIf { it.isNotEmpty() }?.let { it[(stableHash("$key#detail") % it.size).toInt()] }
    ?: AvatarDetail.Companion
  return AvatarLook(shape, detail, stableUnit(key, "phase") * 6f)
}

/**
 * The state of an agent as the list of agents says it. The backend says whether an agent is paused and whether one of its
 * conversations is being answered; it says nothing of thinking, waiting for the person or having finished, so those never
 * show here.
 */
fun avatarState(agent: Agent, settings: AvatarSettings = AvatarSettings()): AvatarState = when {
  agent.paused -> settings.pausedAs
  agent.working -> AvatarState.Working
  else -> AvatarState.Idle
}

/** The pose a state takes the avatar to. A state with no pose in the settings rests. */
fun poseOf(state: AvatarState, settings: AvatarSettings = AvatarSettings()): AvatarPose = settings.poses[state] ?: settings.poses[AvatarState.Idle] ?: AvatarPose()

private fun lerp(a: Float, b: Float, k: Float) = a * (1f - k) + b * k

/** The share of the way to the goal covered in [seconds], from a per-frame share at sixty frames a second. */
fun easeShare(perFrame: Float, seconds: Float): Float = (1.0 - (1.0 - perFrame.coerceIn(0f, 1f)).pow((seconds * 60f).toDouble())).toFloat()

/** This pose moved a share [k] of the way to [to], every value at once, so a change of state never jumps. */
fun AvatarPose.towards(to: AvatarPose, k: Float): AvatarPose = AvatarPose(
  breath = lerp(breath, to.breath, k),
  breathSpeed = lerp(breathSpeed, to.breathSpeed, k),
  sway = lerp(sway, to.sway, k),
  hop = lerp(hop, to.hop, k),
  tilt = lerp(tilt, to.tilt, k),
  shake = lerp(shake, to.shake, k),
  lookX = lerp(lookX, to.lookX, k),
  lookY = lerp(lookY, to.lookY, k),
  open = lerp(open, to.open, k),
  orbit = lerp(orbit, to.orbit, k),
  halo = lerp(halo, to.halo, k),
  grey = lerp(grey, to.grey, k),
  happy = lerp(happy, to.happy, k),
)

/** How the eyes are drawn. */
enum class EyeKind { Dots, Lines, Arcs }

fun eyeKind(pose: AvatarPose, settings: AvatarSettings = AvatarSettings()): EyeKind = when {
  pose.happy > settings.arcsAbove -> EyeKind.Arcs
  pose.open < settings.linesBelow -> EyeKind.Lines
  else -> EyeKind.Dots
}

/** The body's radius in the avatar's 100-unit box, and where its top is for a shape. */
const val BODY_RADIUS = 31f
fun bodyTop(shape: AvatarShape): Float = -BODY_RADIUS * shape.height + 2f

/**
 * The outline of the body as [count] points (x, y pairs) in a box from -50 to 50: a superellipse that breathes with [pose]
 * at time [t] seconds. At rest ([t] 0 and no breath) it is symmetric left to right when the shape does not lean.
 */
fun bodyOutline(shape: AvatarShape, pose: AvatarPose, t: Float, phase: Float, count: Int, swaySpeed: Float): FloatArray {
  val n = count.coerceAtLeast(8)
  val out = FloatArray(n * 2)
  val br = 1f + pose.breath * sin(t * pose.breathSpeed * 2f + phase)
  val sway = pose.sway * sin(t * swaySpeed + phase) * 0.05f
  for (j in 0 until n) {
    val th = j.toFloat() / n * 2f * PI.toFloat()
    val c = cos(th)
    val s = sin(th)
    val r = BODY_RADIUS * br / (abs(c).pow(shape.roundness) + abs(s).pow(shape.roundness)).pow(1f / shape.roundness)
    var x = c * r * shape.width * (1f + sway * s)
    val y = s * r * shape.height / br * (1f + (br - 1f) * 0.4f)
    x += y * shape.lean
    out[j * 2] = x
    out[j * 2 + 1] = y + 2f
  }
  return out
}

/** The vertical hop of a waiting avatar and the squash of its landing, at time [t], both zero when [hop] is zero. */
fun hopAt(hop: Float, t: Float, phase: Float, rate: Float, height: Float): Pair<Float, Float> {
  val p = ((t * rate + phase) % 1f + 1f) % 1f
  val up = if (p < 0.45f) -sin(p / 0.45f * PI.toFloat()) * height else 0f
  val land = if (p >= 0.45f && p < 0.6f) sin((p - 0.45f) / 0.15f * PI.toFloat()) else 0f
  return hop * up to hop * land
}

/** The bounce of done, [since] seconds after it arrived: it dies away and is zero after [lasts] seconds. */
fun settleAt(happy: Float, since: Float, lasts: Float): Float =
  if (since < 0f || since >= lasts) 0f else happy * sin(since * 9f) * exp(-since * 3.5f)

/** What holding an avatar says it is doing, from what the backend has: that it works, that it is paused, or else what it last said or is for. */
enum class LineKind { Working, Paused, Said, Role, Idle }

data class AvatarLine(val kind: LineKind, val text: String? = null)

fun avatarLine(agent: Agent): AvatarLine = when {
  agent.paused -> AvatarLine(LineKind.Paused)
  agent.working -> AvatarLine(LineKind.Working)
  !agent.said.isNullOrBlank() -> AvatarLine(LineKind.Said, agent.said)
  agent.role.isNotBlank() -> AvatarLine(LineKind.Role, agent.role)
  else -> AvatarLine(LineKind.Idle)
}
