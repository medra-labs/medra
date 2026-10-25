package dev.medra.app.ui.agents

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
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
import kotlinx.coroutines.delay
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import dev.medra.app.R
import dev.medra.app.data.Agent
import dev.medra.app.settings.AvatarColors
import dev.medra.app.settings.AvatarFigure
import dev.medra.app.settings.AvatarPose
import dev.medra.app.settings.AvatarSettings
import dev.medra.app.settings.AvatarSoftening
import dev.medra.app.settings.AvatarState
import dev.medra.app.settings.FigureShape
import dev.medra.app.settings.HEAD_R
import dev.medra.app.settings.HEAD_X
import dev.medra.app.settings.HEAD_Y
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.canBlur
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

val LocalAvatarSettings = staticCompositionLocalOf { AvatarSettings() }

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
 * An agent made of the logo (`assets/identity/agents-logo.html`): the head is the logo's large violet circle with two dot
 * eyes, and the agent's detail is the logo's small light bubble, which the head makes room for (cut out of it with a gap and
 * softened) unless it is worn on the face. Which detail an agent gets is [avatarDetail]'s to say.
 *
 * The avatar is the state: it breathes and blinks at rest, looks up and sways when thinking, squints with a dot circling it
 * when working, hops with a soft halo when it waits for the person, tilts and greys with line eyes when blocked, and smiles
 * after a small bounce when done. States ease into each other. With less motion nothing loops, and the state is in the eyes,
 * the colour and the halo alone.
 *
 * The head and the bubble are each drawn once into a layer of their own, blurred and cut back to a hard edge on Android 12
 * and later (the page's goo), and drawn again only when the size or the grey changes; a frame only moves the layers and
 * draws the eyes.
 */
@Composable
fun AgentAvatar(id: String, icon: String?, state: AvatarState, size: Dp, modifier: Modifier = Modifier, contentDescription: String? = null) {
  val settings = LocalAvatarSettings.current
  val reduced = LocalMotion.current.reduced
  val look = remember(id, icon, settings) { avatarLook(id, icon, settings) }
  val paths = remember(look.figure) { FigurePaths(look.figure) }
  val goal by rememberUpdatedState(state)
  val clock = remember(look) { AvatarClock(poseOf(state, settings), state, look.phase) }
  val frame = remember { mutableLongStateOf(0L) }
  val head = rememberGraphicsLayer()
  val bubble = rememberGraphicsLayer()
  val recorded = remember { Recorded() }
  if (!reduced) {
    LaunchedEffect(settings) {
      while (true) {
        withFrameNanos { now -> clock.step(now, goal, settings); frame.longValue = now }
        // At rest it breathes at a lower frame rate (AvatarMotion.restFps); the clock steps by the time that passed.
        val gap = avatarFrameGapMillis(clock.state, clock.sinceChange, settings.motion)
        if (gap > 0) delay(gap)
      }
    }
  }
  val described = if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier
  Canvas(modifier.size(size).then(described)) {
    frame.longValue // read in draw, so each frame redraws without composing again
    val pose = if (reduced) poseOf(state, settings) else clock.pose
    val at = if (reduced) Moment() else clock.moment(settings)
    recorded.ensure(this, head, bubble, paths, pose.grey, settings.colors, settings.softening)
    drawAvatar(look, paths, head, bubble, pose, at, settings, still = reduced)
  }
}

/** What the loops are at in one frame. */
private class Moment(val t: Float = 0f, val blink: Float = 1f, val since: Float = 99f)

/** The pose an avatar is easing through and its own time, kept outside snapshot state since only drawing reads it. */
private class AvatarClock(var pose: AvatarPose, var state: AvatarState, phase: Float) {
  private var last = -1L
  var t = 0f
  private var changedAt = -99f
  val sinceChange: Float get() = t - changedAt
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
    return Moment(t, if (blinking) 0.125f else 1f, t - changedAt)
  }
}

/** A figure's shapes as paths in the 100-unit box, made once. */
private class FigurePaths(val figure: AvatarFigure) {
  val bubble = figure.bubble.map { it to it.toPath() }
  val holes = figure.holes.map { it.toPath() }
  val head = Path().apply { addOval(Rect(Offset(HEAD_X, HEAD_Y), HEAD_R)) }
}

private fun FigureShape.toPath(): Path = when (this) {
  is FigureShape.Circle -> Path().apply { addOval(Rect(Offset(cx, cy), r)) }
  is FigureShape.Ellipse -> Path().apply {
    addOval(Rect(cx - rx, cy - ry, cx + rx, cy + ry))
    if (rotate != 0f) transform(Matrix().apply { translate(cx, cy); rotateZ(rotate); translate(-cx, -cy) })
  }
  is FigureShape.Rect -> Path().apply { addRoundRect(RoundRect(x, y, x + width, y + height, CornerRadius(radius))) }
  is FigureShape.Path -> PathParser().parsePathString(d).toPath()
}

/** What the two layers were last drawn for, so they are drawn again only when that changes. */
private class Recorded {
  private var key: Any? = null

  fun ensure(scope: DrawScope, head: GraphicsLayer, bubble: GraphicsLayer, paths: FigurePaths, grey: Float, colors: AvatarColors, soft: AvatarSoftening) {
    // The grey eases in small steps, so a layer is drawn again a few dozen times while an agent greys, not every frame.
    val steps = (grey.coerceIn(0f, 1f) * 40f).roundToInt()
    val now = listOf(scope.size, steps, paths, colors, soft)
    if (now == key) return
    key = now
    val unit = scope.size.minDimension / 100f
    val g = steps / 40f
    val effect = gooEffect(soft, unit)
    with(scope) {
      head.renderEffect = effect
      head.compositingStrategy = CompositingStrategy.Offscreen
      head.record { scale(unit, unit, Offset.Zero) { drawHead(paths, toned(colors.head, g), soft) } }
      bubble.renderEffect = effect
      bubble.compositingStrategy = CompositingStrategy.Offscreen
      bubble.record { scale(unit, unit, Offset.Zero) { drawBubble(paths, toned(colors.bubble, g)) } }
    }
  }
}

/** The page's softening: a blur of [AvatarSoftening.blur] units cut back to a hard edge. Below Android 12, none. */
private fun gooEffect(soft: AvatarSoftening, unit: Float): androidx.compose.ui.graphics.RenderEffect? {
  if (!canBlur() || soft.blur <= 0f) return null
  val radius = blurRadius(soft.blur * unit)
  val blur = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.DECAL)
  return RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(ColorMatrix(gooMatrix(soft.scale, soft.offset))), blur).asComposeRenderEffect()
}

/** A colour of the avatar with [grey] (0 to 1) of its colour taken away. */
private fun toned(argb: Long, grey: Float): Color {
  val c = Color(argb)
  if (grey <= 0f) return c
  val l = 0.299f * c.red + 0.587f * c.green + 0.114f * c.blue
  return lerp(c, Color(l, l, l, c.alpha), grey)
}

/** The head, with its bubble cut out of it as the page's mask does: each shape with its own stroke, or the gap's. */
private fun DrawScope.drawHead(p: FigurePaths, color: Color, soft: AvatarSoftening) {
  drawPath(p.head, color)
  if (p.figure.onFace) return
  p.bubble.forEach { (shape, path) ->
    if (shape.fill) drawPath(path, Color.Black, blendMode = BlendMode.Clear)
    drawPath(path, Color.Black, style = Stroke(shape.stroke ?: soft.gap, cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = BlendMode.Clear)
  }
}

/** The bubble in its colour, clipped to the head when it is a band across it, with its holes cut through. */
private fun DrawScope.drawBubble(p: FigurePaths, color: Color) {
  val draw: DrawScope.() -> Unit = {
    p.bubble.forEach { (shape, path) ->
      if (shape.fill) drawPath(path, color)
      shape.stroke?.let { drawPath(path, color, style = Stroke(it, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
    }
    p.holes.forEach { drawPath(it, Color.Black, blendMode = BlendMode.Clear) }
  }
  if (p.figure.clipped) clipPath(p.head) { draw() } else draw()
}

/** Draws in the reference page's 100-unit box, the canvas's size. */
private fun DrawScope.drawAvatar(look: AvatarLook, p: FigurePaths, head: GraphicsLayer, bubble: GraphicsLayer, pose: AvatarPose, at: Moment, settings: AvatarSettings, still: Boolean) {
  val m = settings.motion
  val unit = size.minDimension / 100f
  val t = at.t
  val phase = look.phase
  val mark = toned(settings.colors.head, pose.grey)
  val eye = Color(settings.colors.eye)
  val (hopY, land) = if (still) 0f to 0f else hopAt(pose.hop, t, phase, m.hopRate, m.hopHeight)
  val settle = if (still) 0f else settleAt(pose.happy, at.since, m.settleMillis / 1000f)
  val breath = if (still) 0f else breathAt(pose.breath, pose.breathSpeed, t, phase)
  val sy = 1f - breath * 0.6f - land * 0.08f - settle * 0.07f
  val sx = 1f + breath + land * 0.06f + settle * 0.05f
  val shake = if (still) 0f else pose.shake * sin(t * m.shakeSpeed + phase) * m.shakeReach
  val rock = if (still) 0f else pose.sway * sin(t * m.swaySpeed + phase) * m.swayRock
  val foot = Offset(HEAD_X * unit, (HEAD_Y + HEAD_R) * unit)
  val centre = Offset(HEAD_X * unit, HEAD_Y * unit)
  // The halo opens round an agent that waits for the person; with less motion it is one still ring.
  if (pose.halo > 0.01f) {
    val pulse = if (still) 0.25f else ((t * m.haloRate + phase) % 1f)
    drawCircle(mark, (HEAD_R + 4f + pulse * 11f) * unit, centre, alpha = (pose.halo * (1f - pulse) * 0.6f).coerceIn(0f, 1f), style = Stroke(2.5f * unit))
  }
  withTransform({
    translate(shake * unit, hopY * unit)
    rotate(pose.tilt + rock, foot)
    scale(sx, sy, foot)
  }) {
    drawLayer(head)
    drawLayer(bubble)
    scale(unit, unit, Offset.Zero) { drawEyes(look.figure, pose, at, settings, eye) }
  }
  // The dot that circles an agent at work. It is a loop, so with less motion it is not drawn.
  if (!still && pose.orbit > 0.01f) {
    val a = t * m.orbitSpeed + phase
    drawCircle(mark, 4f * unit, centre + Offset(cos(a) * (HEAD_R + 8f) * unit, sin(a) * (HEAD_R + 8f) * unit), alpha = pose.orbit.coerceIn(0f, 1f))
  }
}

private fun DrawScope.drawEyes(figure: AvatarFigure, pose: AvatarPose, at: Moment, settings: AvatarSettings, eye: Color) {
  when (eyeKind(pose, settings)) {
    EyeKind.Arcs -> figure.eyes.forEach { (x, y) ->
      drawPath(Path().apply { moveTo(x - 4.4f, y + 1.5f); quadraticTo(x, y - 4.5f, x + 4.4f, y + 1.5f) }, eye, style = Stroke(2.8f, cap = StrokeCap.Round))
    }
    EyeKind.Lines -> figure.eyes.forEach { (x, y) -> drawLine(eye, Offset(x - 3.8f, y + 1f), Offset(x + 3.8f, y + 1f), 2.8f, StrokeCap.Round) }
    EyeKind.Dots -> {
      val open = max(0.1f, pose.open * at.blink)
      figure.eyes.forEach { (x, y) ->
        val cx = x + pose.lookX * 3.2f
        val cy = y + pose.lookY * 3.2f
        drawOval(eye, Offset(cx - 3.6f, cy - 4.8f * open), androidx.compose.ui.geometry.Size(7.2f, 9.6f * open))
      }
    }
  }
}
