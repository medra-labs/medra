package dev.medra.app.ui.agents

import dev.medra.app.data.Agent
import dev.medra.app.settings.AvatarDetail
import dev.medra.app.settings.AvatarMotion
import dev.medra.app.settings.AvatarPose
import dev.medra.app.settings.AvatarSettings
import dev.medra.app.settings.AvatarFigure
import dev.medra.app.settings.AvatarFigures
import dev.medra.app.settings.AvatarState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** What makes one agent's avatar its own: its detail, how that detail is drawn, and where its loops start. */
data class AvatarLook(val detail: AvatarDetail, val figure: AvatarFigure, val phase: Float)

/**
 * How much a breath swells the avatar at time [t] seconds, from 0 to [breath] and back, eased in and out like the page's
 * breathing (a scale of 1.025 by 0.985 at the top).
 */
fun breathAt(breath: Float, speed: Float, t: Float, phase: Float): Float = breath * (0.5f - 0.5f * cos(t * speed * 2f + phase))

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

/**
 * The detail of the agent [id] with [icon]: the one place that says what each agent wears or carries. Its id wins, then its
 * icon; an agent with neither known gets the settings' fallback, Medra's own bubble.
 */
fun avatarDetail(id: String, icon: String?, settings: AvatarSettings = AvatarSettings()): AvatarDetail =
  settings.details[id] ?: icon?.let { settings.details[it] } ?: settings.fallback

/** The avatar of the agent [id] with [icon]: its detail, drawn as the settings say, and a phase of its own for its loops. */
fun avatarLook(id: String, icon: String?, settings: AvatarSettings = AvatarSettings()): AvatarLook {
  val detail = avatarDetail(id, icon, settings)
  val figure = settings.figures[detail] ?: settings.figures[settings.fallback] ?: AvatarFigures.defaults.getValue(AvatarDetail.General)
  return AvatarLook(detail, figure, stableUnit(id.ifBlank { icon.orEmpty() }, "phase") * 6f)
}

/**
 * The radius to give Android's blur for a Gaussian of [sigma] pixels, the page's `stdDeviation`: Android turns a radius r
 * into a sigma of 0.57735 r + 0.5. Never zero, which the blur refuses.
 */
fun blurRadius(sigma: Float): Float = ((sigma - 0.5f) / 0.57735f).coerceAtLeast(0.01f)

/**
 * The page's `feColorMatrix` in the 0..255 units Android uses: the colour stays and the alpha becomes `scale * a + offset`,
 * which turns a blurred edge back into a hard one.
 */
fun gooMatrix(scale: Float, offset: Float): FloatArray = floatArrayOf(
  1f, 0f, 0f, 0f, 0f,
  0f, 1f, 0f, 0f, 0f,
  0f, 0f, 1f, 0f, 0f,
  0f, 0f, 0f, scale, offset * 255f,
)

/**
 * Whether a generated screen's profile with [icon] is an agent, so it gets an agent's avatar. A profile names agents,
 * skills, connections and apps alike and says nothing more, so an icon the details know (or none, which the screen has
 * always drawn as a bot) is an agent, and anything else keeps its icon in a circle.
 */
fun profileIsAgent(icon: String?, settings: AvatarSettings = AvatarSettings()): Boolean = icon == null || icon in settings.details

/**
 * The state of an agent as the list of agents says it. The backend says whether an agent is paused and whether one of its
 * conversations is being answered; it says nothing of thinking, waiting for the person or having finished, so those never
 * show here.
 */
fun avatarState(agent: Agent, settings: AvatarSettings = AvatarSettings()): AvatarState = when (agentStatus(agent)) {
  AgentStatus.Paused -> settings.pausedAs
  AgentStatus.Waiting -> AvatarState.Waiting
  AgentStatus.Working -> AvatarState.Working
  AgentStatus.Failed -> AvatarState.Blocked
  AgentStatus.Idle -> AvatarState.Idle
}

/** The pose a state takes the avatar to. A state with no pose in the settings rests. */
fun poseOf(state: AvatarState, settings: AvatarSettings = AvatarSettings()): AvatarPose = settings.poses[state] ?: settings.poses[AvatarState.Idle] ?: AvatarPose()

private fun lerp(a: Float, b: Float, k: Float) = a * (1f - k) + b * k

/** The share of the way to the goal covered in [seconds], from a per-frame share at sixty frames a second. */
fun easeShare(perFrame: Float, seconds: Float): Float = (1.0 - (1.0 - perFrame.coerceIn(0f, 1f)).pow((seconds * 60f).toDouble())).toFloat()

/**
 * How long an avatar waits after a frame before it asks for the next: none while it moves to a state or acts one out, and
 * a [AvatarMotion.restFps] frame once it has been in a resting state for [AvatarMotion.settleMillis].
 */
fun avatarFrameGapMillis(state: AvatarState, sinceChangeSeconds: Float, motion: AvatarMotion): Long = when {
  state !in motion.restStates -> 0L
  motion.restFps >= 60 -> 0L
  sinceChangeSeconds * 1000f < motion.settleMillis -> 0L
  else -> 1000L / motion.restFps.coerceAtLeast(1)
}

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
