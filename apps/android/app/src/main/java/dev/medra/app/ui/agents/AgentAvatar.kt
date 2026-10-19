package dev.medra.app.ui.agents

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.res.stringResource
import dev.medra.app.R
import dev.medra.app.data.Agent
import dev.medra.app.settings.AvatarDetail
import dev.medra.app.settings.AvatarPose
import dev.medra.app.settings.AvatarSettings
import dev.medra.app.settings.AvatarState
import dev.medra.app.ui.motion.LocalMotion
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

val LocalAvatarSettings = staticCompositionLocalOf { AvatarSettings() }

/** Where the two eyes sit, left and right of the middle. */
private val EYES = floatArrayOf(-10f, 10f)

/** The one line that holding an agent's avatar shows. */
@Composable
fun avatarLineText(agent: Agent): String {
  val line = avatarLine(agent)
  return when (line.kind) {
    LineKind.Working -> stringResource(R.string.avatar_line_working)
    LineKind.Paused -> stringResource(R.string.agent_paused_label)
    LineKind.Said -> "“${line.text}”"
    LineKind.Role -> line.text.orEmpty()
    LineKind.Idle -> stringResource(R.string.avatar_line_idle)
  }
}

/** An agent's avatar in the state the list of agents gives it. */
@Composable
fun AgentAvatar(agent: Agent, size: Dp, modifier: Modifier = Modifier, state: AvatarState = avatarState(agent, LocalAvatarSettings.current), contentDescription: String? = null) =
  AgentAvatar(agent.id, agent.icon, state, size, modifier, contentDescription)

/**
 * An agent as a soft shape of the logo with two dot eyes, flat, in its own tone of violet and with one detail for what it does
 * (`assets/identity/agents.html`). The avatar is the state: it breathes and blinks at rest, looks up and sways when thinking,
 * squints with a dot circling it when working, hops with a soft halo when it waits for the person, tilts and greys with line
 * eyes when blocked, and smiles after a small bounce when done. States ease into each other. With less motion nothing loops,
 * and the state is in the eyes, the colour and the halo alone.
 */
@Composable
fun AgentAvatar(id: String, icon: String?, state: AvatarState, size: Dp, modifier: Modifier = Modifier, contentDescription: String? = null) {
  val settings = LocalAvatarSettings.current
  val reduced = LocalMotion.current.reduced
  val look = remember(id, icon, settings) { avatarLook(id, icon, settings) }
  val details = remember(look) { DetailPaths(look) }
  val goal by rememberUpdatedState(state)
  val clock = remember(look) { AvatarClock(poseOf(state, settings), state, look.phase) }
  val frame = remember { mutableLongStateOf(0L) }
  val body = remember { Path() }
  if (!reduced) {
    LaunchedEffect(settings) {
      while (true) withFrameNanos { now -> clock.step(now, goal, settings); frame.longValue = now }
    }
  }
  val described = if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier
  Canvas(modifier.size(size).then(described)) {
    frame.longValue // read in draw, so each frame redraws without composing again
    if (reduced) drawAvatar(look, details, body, poseOf(state, settings), Moment(), settings, still = true)
    else drawAvatar(look, details, body, clock.pose, clock.moment(settings), settings, still = false)
  }
}

/** What the loops are at in one frame. */
private class Moment(val t: Float = 0f, val blink: Float = 1f, val since: Float = 99f)

/** The pose an avatar is easing through and its own time, kept outside snapshot state since only drawing reads it. */
private class AvatarClock(var pose: AvatarPose, var state: AvatarState, phase: Float) {
  private var last = -1L
  var t = 0f
  private var changedAt = -99f
  private val random = Random(phase.toBits())
  private var blinkAt = 1f + random.nextFloat() * 3f

  fun step(nanos: Long, goal: AvatarState, settings: AvatarSettings) {
    val dt = if (last < 0) 0f else ((nanos - last) / 1e9f).coerceIn(0f, 0.1f)
    last = nanos
    t += dt
    if (goal != state) { state = goal; changedAt = t }
    pose = pose.towards(poseOf(goal, settings), easeShare(settings.motion.easePerFrame, dt))
    val m = settings.motion
    val blink = m.blinkMillis / 1000f
    if (t > blinkAt + blink) blinkAt = t + (m.blinkGapMinMillis + random.nextFloat() * (m.blinkGapMaxMillis - m.blinkGapMinMillis)) / 1000f
  }

  fun moment(settings: AvatarSettings): Moment {
    val blinking = state != AvatarState.Blocked && state != AvatarState.Done && t > blinkAt && t < blinkAt + settings.motion.blinkMillis / 1000f
    return Moment(t, if (blinking) 0.1f else 1f, t - changedAt)
  }
}

/** The detail's shapes for one look, made once. */
private class DetailPaths(look: AvatarLook) {
  val top = bodyTop(look.shape)
  val cap = Path().apply { moveTo(-19f, top + 1f); lineTo(0f, top - 7f); lineTo(19f, top + 1f); lineTo(0f, top + 8f); close() }
  val tassel = Path().apply { moveTo(12f, top + 3f); quadraticTo(15f, top + 8f, 14f, top + 13f) }
  val leafDeep = Path().apply { moveTo(0f, top + 5f); cubicTo(-1f, top - 3f, -6f, top - 9f, -13f, top - 9f); cubicTo(-12f, top - 2f, -6f, top + 3f, 0f, top + 4f); close() }
  val leafSoft = Path().apply { moveTo(1f, top + 5f); cubicTo(2f, top - 5f, 7f, top - 12f, 14f, top - 12f); cubicTo(14f, top - 3f, 8f, top + 3f, 1f, top + 4f); close() }
  val arcs = EYES.map { x -> Path().apply { moveTo(x - 4.4f, 1.5f); quadraticTo(x, -4.5f, x + 4.4f, 1.5f) } }
}

private fun hsl(hue: Float, saturation: Float, light: Float, grey: Float): Color =
  Color.hsl(((hue % 360f) + 360f) % 360f, (saturation * (1f - grey.coerceIn(0f, 1f)) / 100f).coerceIn(0f, 1f), (light / 100f).coerceIn(0f, 1f))

/** The body's outline smoothed through its points, as the reference page does (Catmull-Rom to cubic curves). */
private fun Path.outline(points: FloatArray) {
  rewind()
  val n = points.size / 2
  fun x(i: Int) = points[((i % n + n) % n) * 2]
  fun y(i: Int) = points[((i % n + n) % n) * 2 + 1]
  moveTo(x(0), y(0))
  for (j in 0 until n) {
    cubicTo(x(j) + (x(j + 1) - x(j - 1)) / 6f, y(j) + (y(j + 1) - y(j - 1)) / 6f, x(j + 1) - (x(j + 2) - x(j)) / 6f, y(j + 1) - (y(j + 2) - y(j)) / 6f, x(j + 1), y(j + 1))
  }
  close()
}

/** Draws in a box of 100 units centred on the canvas, the reference page's viewBox. */
private fun DrawScope.drawAvatar(look: AvatarLook, d: DetailPaths, body: Path, pose: AvatarPose, at: Moment, settings: AvatarSettings, still: Boolean) {
  val m = settings.motion
  val tones = settings.tones
  val shape = look.shape
  val unit = size.minDimension / 100f
  val t = at.t
  val phase = look.phase
  val fill = hsl(shape.hue, tones.bodySaturation, shape.light, pose.grey)
  val soft = hsl(shape.hue, tones.softSaturation, min(tones.softMax, shape.light + tones.softLift), pose.grey)
  val deep = hsl(shape.hue, tones.deepSaturation, max(tones.deepMin, shape.light - tones.deepDrop), pose.grey)
  val mark = hsl(shape.hue, tones.markSaturation, shape.light - tones.markDrop, pose.grey)
  val eye = Color(tones.eye)
  body.outline(bodyOutline(shape, pose, t, phase, settings.outlinePoints, m.swaySpeed))
  val (hopY, land) = if (still) 0f to 0f else hopAt(pose.hop, t, phase, m.hopRate, m.hopHeight)
  val settle = if (still) 0f else settleAt(pose.happy, at.since, m.settleMillis / 1000f)
  val sy = 1f - land * 0.08f - settle * 0.07f
  val sx = 1f + land * 0.06f + settle * 0.05f
  val shake = if (still) 0f else pose.shake * sin(t * m.shakeSpeed + phase) * m.shakeReach
  val rock = if (still) 0f else pose.sway * sin(t * m.swaySpeed + phase) * m.swayRock
  withTransform({
    translate(size.width / 2f, size.height / 2f)
    scale(unit, unit, Offset.Zero)
  }) {
    // The halo opens round an agent that waits for the person; with less motion it is one still ring.
    if (pose.halo > 0.01f) {
      val pulse = if (still) 0.25f else ((t * m.haloRate + phase) % 1f)
      drawCircle(mark, 37f + pulse * 11f, Offset.Zero, alpha = (pose.halo * (1f - pulse) * 0.6f).coerceIn(0f, 1f), style = Stroke(2.5f))
    }
    withTransform({
      translate(shake, hopY + 40f * (1f - sy))
      rotate(pose.tilt + rock, Offset(0f, 30f))
      scale(sx, sy, Offset.Zero)
    }) {
      when (look.detail) {
        AvatarDetail.Tab -> rotate(12f, Offset(20f, d.top)) { drawRoundRect(deep, Offset(13f, d.top - 8f), Size(14f, 18f), CornerRadius(5f)) }
        AvatarDetail.Sprout -> { drawPath(d.leafDeep, deep); drawPath(d.leafSoft, soft) }
        else -> Unit
      }
      drawPath(body, fill)
      when (look.detail) {
        AvatarDetail.Companion -> rotate(-18f, Offset(21f, 19f)) { drawOval(soft, Offset(8f, 7f), Size(26f, 24f)) }
        AvatarDetail.Cap -> {
          drawPath(d.cap, deep)
          drawPath(d.cap, deep, style = Stroke(3f, join = StrokeJoin.Round))
          drawPath(d.tassel, deep, style = Stroke(2f, cap = StrokeCap.Round))
          drawCircle(deep, 2.4f, Offset(14f, d.top + 14f))
        }
        AvatarDetail.Band -> clipPath(body) { drawRect(soft, Offset(-50f, d.top + 8f), Size(100f, 6.5f)) }
        AvatarDetail.Coin -> { drawCircle(soft, 10.5f, Offset(26f, 20f)); drawCircle(deep, 5.5f, Offset(26f, 20f), style = Stroke(2f)) }
        else -> Unit
      }
      when (eyeKind(pose, settings)) {
        EyeKind.Arcs -> d.arcs.forEach { drawPath(it, eye, style = Stroke(2.8f, cap = StrokeCap.Round)) }
        EyeKind.Lines -> EYES.forEach { x -> drawLine(eye, Offset(x - 3.8f, 1f), Offset(x + 3.8f, 1f), 2.8f, StrokeCap.Round) }
        EyeKind.Dots -> {
          val open = max(0.1f, pose.open * at.blink)
          EYES.forEach { x -> drawOval(eye, Offset(x + pose.lookX * 3.2f - 3.4f, pose.lookY * 3.2f - 4.6f * open), Size(6.8f, 9.2f * open)) }
        }
      }
    }
    // The dot that circles an agent at work. It is a loop, so with less motion it is not drawn.
    if (!still && pose.orbit > 0.01f) {
      val a = t * m.orbitSpeed + phase
      drawCircle(mark, 4f, Offset(cos(a) * 41f, sin(a) * 41f + 2f), alpha = pose.orbit.coerceIn(0f, 1f))
    }
  }
}
