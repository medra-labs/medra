package dev.medra.app.ui.render.apps

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.contract.Piece
import dev.medra.app.contract.Vessel
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.rememberCounted
import dev.medra.app.ui.motion.rememberGrown
import dev.medra.app.ui.render.LocalLive
import dev.medra.app.ui.render.LocalSay
import dev.medra.app.ui.render.LocalTap
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rememberPicked
import dev.medra.app.ui.render.scaleColor
import kotlin.math.PI
import kotlin.math.sin

private fun TextStyle.figures() = copy(fontFeatureSettings = "tnum")

@Composable
private fun water(look: AppPieceLook): Color = if (isSystemInDarkTheme()) look.waterDark else look.waterLight

/** A tap on a piece with an action: tell the session, or say the piece's words when a model wrote it with none. */
@Composable
private fun rememberAct(id: String?, words: String): (() -> Unit)? {
  val tap = LocalTap.current
  val say = LocalSay.current
  return when {
    id != null -> ({ tap(id) })
    say != null -> ({ say(words) })
    else -> null
  }
}

// --- Fill: a glass, a bottle or a ring that fills ----------------------------------------------------------------------

/**
 * A vessel that fills to its value. The water rises on the one curve when the value changes, and its surface swells slowly
 * while it is on screen; with reduced motion it is level and still. A tap runs its action (a glass adds the first cup, a
 * ring marks the habit done).
 */
@Composable
fun PieceFill(p: Piece.Fill) {
  val look = LocalAppPieceLook.current
  val motion = LocalMotion.current
  val colors = MaterialTheme.colorScheme
  val haptic = LocalHapticFeedback.current
  val act = rememberAct(p.id, p.label)
  val target = p.value.toFloat().coerceIn(0f, 1f)
  val level by rememberGrown(target)
  val tint = water(look)
  val vessel = p.vessel ?: Vessel.Glass
  val swell = if (motion.reduced || vessel == Vessel.Ring) 0f else rememberInfiniteTransition(label = "swell").animateFloat(0f, 1f, infiniteRepeatable(tween(look.waveMillis, easing = LinearEasing), RepeatMode.Restart), label = "wave").value
  val label by rememberCounted(p.label)
  val described = listOfNotNull(p.label, p.sub).joinToString(", ")
  Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val shape = if (vessel == Vessel.Ring) CircleShape else RoundedCornerShape(28.dp)
    Box(
      Modifier.size(if (vessel == Vessel.Ring) look.vesselHeight * 0.8f else look.vesselHeight * 0.72f, if (vessel == Vessel.Ring) look.vesselHeight * 0.8f else look.vesselHeight)
        .then(if (act != null) Modifier.pressTone(shape) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); act() } else Modifier)
        .semantics(mergeDescendants = true) { contentDescription = described },
      contentAlignment = Alignment.Center,
    ) {
      Canvas(Modifier.fillMaxSize()) {
        if (vessel == Vessel.Ring) {
          val w = 14.dp.toPx()
          val arc = Size(size.width - w, size.height - w)
          val c = if (target >= 1f) scaleColor(1.0) else colors.onSurface
          drawArc(colors.surfaceContainer, 0f, 360f, false, Offset(w / 2, w / 2), arc, style = Stroke(w))
          if (level > 0f) drawArc(c, -90f, 360f * level, false, Offset(w / 2, w / 2), arc, style = Stroke(w, cap = StrokeCap.Round))
          return@Canvas
        }
        val outline = vesselPath(vessel, size)
        drawPath(outline, colors.surfaceContainer)
        clipPath(outline) {
          val top = size.height * (1f - level)
          val amp = look.waveHeight.toPx() * if (level in 0.01f..0.99f) 1f else 0f
          val water = Path().apply {
            moveTo(0f, size.height)
            val steps = 24
            for (i in 0..steps) {
              val x = size.width * i / steps
              val y = top + amp * sin(2 * PI * (i.toFloat() / steps + swell)).toFloat()
              lineTo(x, y)
            }
            lineTo(size.width, size.height)
            close()
          }
          drawPath(water, tint.copy(alpha = 0.85f))
        }
      }
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.headlineMedium.figures(), fontWeight = FontWeight.SemiBold, color = colors.onSurface, maxLines = 1)
      }
    }
    if (p.sub != null) Meta(p.sub)
  }
}

/** The outline of a glass (narrower at the foot) or a bottle (a neck and shoulders), filling [size]. */
private fun vesselPath(vessel: Vessel, size: Size): Path = Path().apply {
  val w = size.width
  val h = size.height
  if (vessel == Vessel.Bottle) {
    val neck = w * 0.34f
    val shoulder = h * 0.22f
    val r = w * 0.18f
    moveTo((w - neck) / 2, 0f)
    lineTo((w + neck) / 2, 0f)
    lineTo((w + neck) / 2, h * 0.08f)
    cubicTo(w, h * 0.12f, w, shoulder * 0.8f, w, shoulder + r)
    lineTo(w, h - r)
    quadraticTo(w, h, w - r, h)
    lineTo(r, h)
    quadraticTo(0f, h, 0f, h - r)
    lineTo(0f, shoulder + r)
    cubicTo(0f, shoulder * 0.8f, 0f, h * 0.12f, (w - neck) / 2, h * 0.08f)
    close()
  } else {
    val foot = w * 0.12f
    val r = w * 0.1f
    moveTo(0f, 0f)
    lineTo(w, 0f)
    lineTo(w - foot, h - r)
    quadraticTo(w - foot - 2f, h, w - foot - r, h)
    lineTo(foot + r, h)
    quadraticTo(foot + 2f, h, foot, h - r)
    close()
  }
}

// --- Presets: quick adds ------------------------------------------------------------------------------------------------

/** A row of buttons, each a preset amount. A tap picks it (the screen's variable) and then runs the action that logs it. */
@Composable
fun PiecePresets(p: Piece.Presets) {
  val colors = MaterialTheme.colorScheme
  val haptic = LocalHapticFeedback.current
  val tap = LocalTap.current
  val say = LocalSay.current
  val pick = rememberPicked(p.id, p.selected, -1)
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    p.options.forEachIndexed { i, o ->
      val add = stringResource(R.string.piece_add, o.label)
      Column(
        Modifier.weight(1f).background(colors.surfaceContainer, RoundedCornerShape(18.dp))
          .pressTone(RoundedCornerShape(18.dp)) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            if (pick.bind(i)) p.id?.let(tap) else say?.invoke(o.label)
          }
          .semantics { contentDescription = add }
          .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        lucide("plus")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
        Text(o.label, style = MaterialTheme.typography.labelLarge.figures(), fontWeight = FontWeight.Medium, color = colors.onSurface, maxLines = 1)
      }
    }
  }
}

// --- Timer: a session with a breathing circle -------------------------------------------------------------------------

/**
 * A session timer that runs on the phone and asks the model nothing. The lengths are chips while it is stopped; start,
 * pause and reset are under it. With a pace, a circle breathes: it grows breathing in, holds, shrinks breathing out, and
 * the phase is written inside it (reduced motion keeps the circle still and the words). The time is kept from the
 * clock, not from frames, so a session that was in the background is where it should be when it comes back. At the end
 * the bell rings (as the system allows) and the action logs the session. The screen stays on while it runs.
 */
@Composable
fun PieceTimer(p: Piece.Timer) {
  val look = LocalAppPieceLook.current
  val motion = LocalMotion.current
  val colors = MaterialTheme.colorScheme
  val context = LocalContext.current
  val view = LocalView.current
  val tap = LocalTap.current
  val haptic = LocalHapticFeedback.current
  val pick = rememberPicked(p.id, p.selected, 0)
  val index = pick.index.coerceIn(0, p.lengths.lastIndex)
  val total = p.lengths[index].toLong() * 1000
  // Time already run before the current stretch, and when the current stretch started (0 while stopped).
  var banked by rememberSaveable(p.id, index) { mutableLongStateOf(0L) }
  var startedAt by rememberSaveable(p.id, index) { mutableLongStateOf(0L) }
  var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
  var finished by rememberSaveable(p.id) { mutableStateOf(false) }
  val running = startedAt > 0L
  val elapsed = (banked + if (running) now - startedAt else 0L).coerceAtMost(total)
  val left = total - elapsed
  LaunchedEffect(running) {
    while (running) {
      withFrameMillis { now = SystemClock.elapsedRealtime() }
      if (banked + (SystemClock.elapsedRealtime() - startedAt) >= total) {
        banked = total
        startedAt = 0L
        finished = true
        if (p.bell != false) Bell.ring(context, look)
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        p.id?.let(tap)
        break
      }
    }
  }
  DisposableEffect(running) {
    view.keepScreenOn = running
    onDispose { view.keepScreenOn = false }
  }
  val breath = breathAt(elapsed / 1000.0, p.inhale ?: 0.0, p.hold ?: 0.0, p.exhale ?: 0.0, p.rest ?: 0.0, look.breathSmallest)
  val phaseWord = when (breath?.phase) {
    BreathPhase.In -> stringResource(R.string.breathe_in)
    BreathPhase.Hold -> stringResource(R.string.breathe_hold)
    BreathPhase.Out -> stringResource(R.string.breathe_out)
    BreathPhase.Rest -> stringResource(R.string.breathe_rest)
    null -> null
  }
  val scale = if (running && breath != null && !motion.reduced) breath.scale else if (breath != null && elapsed == 0L) look.breathSmallest else 1f
  val minute = stringResource(R.string.unit_minute_short)
  val second = stringResource(R.string.unit_second_short)
  val hour = stringResource(R.string.unit_hour_short)
  val doneWord = stringResource(R.string.timer_done)
  val tint = colors.onSurface
  Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
    if (p.label != null) Meta(p.label)
    Box(Modifier.size(look.breathSize), contentAlignment = Alignment.Center) {
      Canvas(Modifier.fillMaxSize()) {
        val r = size.minDimension / 2
        drawCircle(colors.surfaceContainer, r)
        drawCircle(tint.copy(alpha = 0.10f), r * scale)
        // The session's share, as a thin ring round the edge.
        val share = if (total > 0) elapsed.toFloat() / total else 0f
        val w = 3.dp.toPx()
        if (share > 0f) drawArc(tint.copy(alpha = 0.7f), -90f, 360f * share, false, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = Stroke(w, cap = StrokeCap.Round))
      }
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
      ) {
        Text(clock((left + 999) / 1000), style = MaterialTheme.typography.headlineMedium.figures(), fontWeight = FontWeight.SemiBold)
        val under = when {
          finished && elapsed >= total -> doneWord
          running && phaseWord != null -> phaseWord
          else -> null
        }
        Text(under ?: " ", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      }
    }
    if (!running && elapsed == 0L && p.lengths.size > 1) {
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        p.lengths.forEachIndexed { i, s ->
          val on = i == index
          val ground by animateColorAsState(if (on) colors.primary else colors.surfaceContainer, motion.press(), label = "length tone")
          val ink by animateColorAsState(if (on) colors.onPrimary else colors.onSurface, motion.press(), label = "length ink")
          Text(
            lengthLabel(s, minute, second, hour),
            style = MaterialTheme.typography.labelLarge.figures(),
            color = ink,
            modifier = Modifier.background(ground, CircleShape).pressTone(CircleShape, role = Role.RadioButton) { if (!pick.bind(i)) pick.set(i); finished = false }
              .semantics { selected = on }.padding(horizontal = 16.dp, vertical = 9.dp),
          )
        }
      }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
      val startWord = stringResource(if (running) R.string.timer_pause else if (elapsed in 1 until total) R.string.timer_resume else R.string.timer_start)
      TimerButton(startWord, if (running) "pause" else "play", solid = true) {
        if (running) {
          banked += SystemClock.elapsedRealtime() - startedAt
          startedAt = 0L
        } else {
          if (elapsed >= total) banked = 0L
          finished = false
          now = SystemClock.elapsedRealtime()
          startedAt = now
        }
      }
      if (elapsed > 0L || running) TimerButton(stringResource(R.string.timer_reset), "rotate-ccw", solid = false) {
        banked = 0L
        startedAt = 0L
        finished = false
      }
    }
  }
}

@Composable
private fun TimerButton(label: String, icon: String, solid: Boolean, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.background(if (solid) colors.primary else colors.surfaceContainer, CircleShape).pressTone(CircleShape, onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    lucide(icon)?.let { Icon(it, null, Modifier.size(18.dp), tint = if (solid) colors.onPrimary else colors.onSurface) }
    Text(label, style = MaterialTheme.typography.labelLarge, color = if (solid) colors.onPrimary else colors.onSurface)
  }
}

// --- Calendar: a month of done days -----------------------------------------------------------------------------------

/**
 * A month as a grid. A day's share fills its tile in one hue, stronger as it is more done; with scores the tile takes its
 * colour on the better-or-worse scale instead. Days that are not due are faint, today is set in a heavier weight, and the
 * tiles come in one after another.
 */
@Composable
fun PieceCalendar(p: Piece.Calendar) {
  val look = LocalAppPieceLook.current
  val colors = MaterialTheme.colorScheme
  val names = p.weekdays ?: listOf("M", "T", "W", "T", "F", "S", "S")
  val off = p.off.orEmpty().toSet()
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (p.label != null) Meta(p.label)
    Row(Modifier.fillMaxWidth()) { names.forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center) } }
    monthCells(p.first, p.values.size).forEach { week ->
      Row(Modifier.fillMaxWidth()) {
        week.forEach { day ->
          Box(Modifier.weight(1f).height(look.daySize + 4.dp), contentAlignment = Alignment.Center) {
            if (day >= 0) {
              val value = p.values[day]
              val grown by rememberGrown(value.toFloat(), day / 3)
              val score = p.scores?.getOrNull(day)
              val ground = if (score != null && value > 0) scaleColor(score).copy(alpha = 0.25f + 0.75f * grown) else colors.onSurface.copy(alpha = 0.12f + 0.68f * grown)
              val isToday = day == p.today
              val ink = if (value >= 0.5 && (score == null)) colors.surface else colors.onSurface
              Box(
                Modifier.size(look.daySize).alpha(if (day in off) look.offAlpha else 1f)
                  .background(if (value > 0) ground else colors.surfaceContainer, CircleShape),
                contentAlignment = Alignment.Center,
              ) {
                Text("${day + 1}", style = MaterialTheme.typography.labelSmall.figures(), fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal, color = if (value > 0) ink else colors.onSurfaceVariant)
              }
            }
          }
        }
      }
    }
  }
}

// --- Faces: how the day was -------------------------------------------------------------------------------------------

/** Faces from worst to best, drawn: the mouth turns up with the score. The picked one takes its colour on the scale. */
@Composable
fun PieceFaces(p: Piece.Faces) {
  val look = LocalAppPieceLook.current
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val haptic = LocalHapticFeedback.current
  val say = LocalSay.current
  val pick = rememberPicked(p.id, p.selected, -1)
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
    p.options.forEachIndexed { i, o ->
      val on = i == pick.index
      val ground by animateColorAsState(if (on) scaleColor(o.score) else colors.surfaceContainer, motion.press(), label = "face tone")
      val ink by animateColorAsState(if (on) Color(0xFF1F2328) else colors.onSurfaceVariant, motion.press(), label = "face ink")
      Column(
        Modifier.pressTone(RoundedCornerShape(16.dp), role = Role.RadioButton) {
          haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          if (!pick.bind(i)) { pick.set(i); say?.invoke(o.label) }
        }.semantics(mergeDescendants = true) { selected = on; contentDescription = o.label }.padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Canvas(Modifier.size(look.faceSize)) {
          drawCircle(ground)
          val eye = size.width * 0.06f
          drawCircle(ink, eye, Offset(size.width * 0.35f, size.height * 0.40f))
          drawCircle(ink, eye, Offset(size.width * 0.65f, size.height * 0.40f))
          val curve = smile(o.score) * size.height * 0.12f
          val mouth = Path().apply {
            moveTo(size.width * 0.32f, size.height * 0.64f - curve / 2)
            quadraticTo(size.width * 0.5f, size.height * 0.64f + curve, size.width * 0.68f, size.height * 0.64f - curve / 2)
          }
          drawPath(mouth, ink, style = Stroke(size.width * 0.06f, cap = StrokeCap.Round))
        }
        Text(o.label, style = MaterialTheme.typography.labelSmall, color = if (on) colors.onSurface else colors.onSurfaceVariant, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
      }
    }
  }
}

// --- Tags: pick several -----------------------------------------------------------------------------------------------

@Composable
fun PieceTags(p: Piece.Tags) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val live = LocalLive.current
  var picked by remember(p.picked) { mutableStateOf(p.picked.orEmpty().toSet()) }
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    p.options.forEach { label ->
      val on = label in picked
      val ground by animateColorAsState(if (on) colors.primary else colors.surfaceContainer, motion.press(), label = "tag tone")
      val ink by animateColorAsState(if (on) colors.onPrimary else colors.onSurface, motion.press(), label = "tag ink")
      Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = ink,
        modifier = Modifier.background(ground, CircleShape).pressTone(CircleShape, role = Role.Checkbox) {
          picked = if (on) picked - label else picked + label
          p.id?.let { live?.write(it, "picked", p.options.filter { o -> o in picked }) }
        }.semantics { selected = on }.padding(horizontal = 14.dp, vertical = 8.dp),
      )
    }
  }
}

// --- List: lines with an undo -----------------------------------------------------------------------------------------

/** Plain lines, newest first. The first one can be undone in place; with none, a quiet line says so. */
@Composable
fun PieceLines(p: Piece.Lines) {
  val colors = MaterialTheme.colorScheme
  val look = LocalAppPieceLook.current
  val act = rememberAct(p.id, p.undo ?: "")
  var all by remember { mutableStateOf(false) }
  Column(Modifier.fillMaxWidth().animateContentSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    if (p.items.isEmpty()) {
      if (p.empty != null) Meta(p.empty, Modifier.padding(vertical = 6.dp))
      return@Column
    }
    val shown = if (all) p.items else p.items.take(look.listLines)
    shown.forEachIndexed { i, item ->
      Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        item.icon?.let { name -> lucide(name)?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) } }
        Column(Modifier.weight(1f)) {
          Text(item.title, style = MaterialTheme.typography.bodyLarge.figures(), color = colors.onSurface)
          if (item.text != null) Meta(item.text)
        }
        if (item.meta != null) Text(item.meta, style = MaterialTheme.typography.labelMedium.figures(), color = colors.onSurfaceVariant)
        if (i == 0 && p.undo != null && act != null) {
          Row(
            Modifier.background(colors.surfaceContainer, CircleShape).pressTone(CircleShape, onClick = act).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            lucide("undo-2")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onSurface) }
            Text(p.undo, style = MaterialTheme.typography.labelMedium, color = colors.onSurface)
          }
        }
      }
    }
    if (p.items.size > look.listLines) {
      Text(
        stringResource(if (all) R.string.list_fewer else R.string.list_more, p.items.size - look.listLines),
        style = MaterialTheme.typography.labelMedium,
        color = colors.onSurfaceVariant,
        modifier = Modifier.pressTone(CircleShape) { all = !all }.padding(vertical = 8.dp),
      )
    }
  }
}

// --- Sets: weight and reps for an exercise ----------------------------------------------------------------------------

/**
 * Logs a set the way gym logs do: pick the exercise and its last weight and reps are already there; adjust them with the
 * steppers and log. The pick and both figures are the screen's variables, so the action sends what is shown.
 */
@Composable
fun PieceSets(p: Piece.Sets) {
  val look = LocalAppPieceLook.current
  val colors = MaterialTheme.colorScheme
  val live = LocalLive.current
  val tap = LocalTap.current
  val haptic = LocalHapticFeedback.current
  val motion = LocalMotion.current
  val pick = rememberPicked(p.id, p.selected, 0)
  val index = pick.index.coerceIn(0, p.exercises.lastIndex)
  val exercise = p.exercises[index]
  var weight by remember(p.weight, index) { mutableDoubleStateOf(p.weight ?: exercise.weight) }
  var reps by remember(p.reps, index) { mutableIntStateOf(p.reps ?: exercise.reps) }
  fun write(key: String, value: Double) { p.id?.let { live?.write(it, key, value) } }
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    if (p.exercises.size > 1) {
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        p.exercises.forEachIndexed { i, e ->
          val on = i == index
          val ground by animateColorAsState(if (on) colors.primary else colors.surfaceContainer, motion.press(), label = "exercise tone")
          val ink by animateColorAsState(if (on) colors.onPrimary else colors.onSurface, motion.press(), label = "exercise ink")
          Text(
            e.name,
            style = MaterialTheme.typography.labelLarge,
            color = ink,
            modifier = Modifier.background(ground, CircleShape).pressTone(CircleShape, role = Role.RadioButton) {
              if (!pick.bind(i)) pick.set(i)
              weight = e.weight
              reps = e.reps
              write("weight", e.weight)
              write("reps", e.reps.toDouble())
            }.semantics { selected = on }.padding(horizontal = 14.dp, vertical = 8.dp),
          )
        }
      }
    }
    if (exercise.last != null) Meta(stringResource(R.string.sets_last, exercise.last))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Stepper(stringResource(R.string.sets_weight), figure(weight) + (p.unit?.let { " $it" } ?: ""), Modifier.weight(1f), onMinus = {
        weight = stepped(weight, look.weightStep, -1); write("weight", weight)
      }, onPlus = { weight = stepped(weight, look.weightStep, 1); write("weight", weight) })
      Stepper(stringResource(R.string.sets_reps), reps.toString(), Modifier.weight(1f), onMinus = {
        reps = (reps - 1).coerceAtLeast(0); write("reps", reps.toDouble())
      }, onPlus = { reps += 1; write("reps", reps.toDouble()) })
    }
    val label = p.log ?: stringResource(R.string.sets_log)
    Text(
      label,
      style = MaterialTheme.typography.labelLarge,
      color = colors.onPrimary,
      textAlign = TextAlign.Center,
      modifier = Modifier.fillMaxWidth().background(colors.primary, CircleShape).pressTone(CircleShape, enabled = p.id != null) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        p.id?.let(tap)
      }.padding(vertical = 13.dp),
    )
  }
}

@Composable
private fun Stepper(label: String, value: String, modifier: Modifier, onMinus: () -> Unit, onPlus: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val shown by rememberCounted(value)
  Column(modifier.background(colors.surfaceVariant, RoundedCornerShape(18.dp)).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Meta(label)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      StepButton("minus", stringResource(R.string.step_less, label), onMinus)
      Text(shown, Modifier.width(76.dp).semantics { stateDescription = value }, style = MaterialTheme.typography.titleLarge.figures(), fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1)
      StepButton("plus", stringResource(R.string.step_more, label), onPlus)
    }
  }
}

@Composable
private fun StepButton(icon: String, description: String, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Box(Modifier.size(36.dp).background(colors.surfaceContainer, CircleShape).pressTone(CircleShape, onClick = onClick).semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
    lucide(icon)?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurface) }
  }
}
