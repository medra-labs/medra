package dev.medra.app.ui.actions

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.contract.Tone
import dev.medra.app.ui.motion.ElasticEase
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.toneColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * `Danger` for what cannot be undone: the confirm, and the square while it acts, in the danger colour. `Warning` for what
 * puts something away but can be undone. `Neutral` for what asks but means nothing coloured, such as a pause.
 */
enum class ConfirmTone { Danger, Warning, Neutral }

/** `Surface` is a flat square in its own tone at rest; `Ghost` has no fill until it asks, for a row of quiet actions. */
enum class ConfirmVariant { Surface, Ghost }

/**
 * An action that asks before it acts, in its own place, with no dialog (elastic-ui's ConfirmButton). At rest a small flat
 * square with its icon. Pressed, it becomes the question: the square widens into a pill, the icon's detail moves (a bin's
 * lid tips open), and the pill splits in two, the answers' half a tone deeper with its tail pointing back at the icon,
 * holding a confirm in the tone's colour and a cancel. Confirmed, the question fades, the pill folds back to its square
 * and takes a tint of the tone while the action runs (a turning arc), which turns into a check, or into what went wrong,
 * before it is itself again. Back, the cancel, or a touch elsewhere (see [AskHost]) take it back.
 *
 * [onConfirm] is called when the action starts; [action] is the work, and says whether it worked. Both are optional: a
 * button whose answer is somebody else's work (a proposal being allowed) only needs [onConfirm]. [onAsking] and [onBusy]
 * tell a screen when the question is out and when the button is away from rest. [rest] is the tone of the square, so it
 * can be told apart from what it sits on.
 */
@Composable
fun ConfirmButton(
  label: String,
  confirmLabel: String,
  cancelLabel: String,
  modifier: Modifier = Modifier,
  tone: ConfirmTone = ConfirmTone.Danger,
  variant: ConfirmVariant = ConfirmVariant.Surface,
  rest: Color = MaterialTheme.colorScheme.surfaceContainer,
  enabled: Boolean = true,
  size: Dp = actionSettings().size,
  glyph: @Composable (open: Boolean, color: Color, modifier: Modifier) -> Unit = { open, color, m -> BinGlyph(open, color, m) },
  onAsking: (Boolean) -> Unit = {},
  onBusy: (Boolean) -> Unit = {},
  onConfirm: () -> Unit = {},
  action: (suspend () -> Boolean)? = null,
) {
  val look = actionSettings()
  val colors = MaterialTheme.colorScheme
  val scope = rememberCoroutineScope()
  var state by remember { mutableStateOf(ConfirmState.Rest) }
  var confirmed by remember { mutableStateOf(false) }
  val asking = state == ConfirmState.Asking
  val toneInk = when (tone) {
    ConfirmTone.Danger -> toneColor(Tone.Danger)
    ConfirmTone.Warning -> toneColor(Tone.Warn)
    ConfirmTone.Neutral -> colors.onSurface
  }

  // The question fades first; then the action starts, or the pill folds back.
  fun leave() {
    scope.launch {
      delay(look.leaveMillis.toLong())
      state = state.afterLeaving(confirmed)
      onBusy(state != ConfirmState.Rest)
      if (state == ConfirmState.Working) {
        onConfirm()
        val worked = try { action?.invoke() ?: true } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
        state = state.afterWork(worked)
        delay(look.confirmResultMillis.toLong())
        state = ConfirmState.Rest
        onBusy(false)
      }
    }
  }
  fun cancel() {
    state = state.afterCancel()
    if (state == ConfirmState.Leaving) { confirmed = false; leave() }
  }
  fun confirm() {
    state = state.afterConfirm()
    if (state == ConfirmState.Leaving) { confirmed = true; leave() }
  }
  fun press() {
    when (state) {
      ConfirmState.Rest -> { state = state.afterPress(); onAsking(true) }
      ConfirmState.Asking -> cancel()
      else -> Unit
    }
  }
  BackHandler(asking) { cancel() }
  var bounds by remember { mutableStateOf(Rect.Zero) }
  val host = LocalAskHost.current
  if (host != null) DisposableEffect(asking) {
    val handle = AskHandle({ bounds }, ::cancel)
    if (asking) host.open(handle)
    onDispose { host.close(handle) }
  }
  LaunchedEffect(asking) { if (!asking) onAsking(false) }

  val width by animateDpAsState(confirmWidth(asking, size, look.answerSize), tween(look.pillMillis, easing = ElasticEase.Emphasized), label = "confirm width")
  val corner by animateDpAsState(if (variant == ConfirmVariant.Ghost && state == ConfirmState.Rest) SquareCorner else confirmCorner(size), tween(look.pillMillis, easing = ElasticEase.Emphasized), label = "confirm corner")
  val tint = when (tone) { ConfirmTone.Danger -> look.dangerTint; ConfirmTone.Warning -> look.warningTint; ConfirmTone.Neutral -> 0f }
  val pill by animateColorAsState(
    when {
      state.tinted() && tone != ConfirmTone.Neutral -> lerp(rest, toneInk, tint)
      variant == ConfirmVariant.Ghost && state == ConfirmState.Rest -> rest.copy(alpha = 0f)
      else -> rest
    },
    tween(look.pillMillis, easing = ElasticEase.Emphasized),
    label = "confirm pill",
  )
  val ink by animateColorAsState(if (state.tinted()) toneInk else colors.onSurfaceVariant, tween(look.glyphMillis, easing = ElasticEase.InOut), label = "confirm ink")
  val askIn by animateFloatAsState(
    if (asking) 1f else 0f,
    tween(if (asking) look.askInMillis else look.askOutMillis, if (asking) look.askInDelayMillis else 0, ElasticEase.Emphasized),
    label = "confirm ask",
  )
  val pillShape = RoundedCornerShape(corner)
  Row(
    modifier
      .onGloballyPositioned { bounds = it.boundsInWindow() }
      .width(width)
      .height(size)
      .clip(pillShape)
      .background(pill),
  ) {
    Hint(label, forceShown = false) {
      Box(
        Modifier
          .size(size)
          .alpha(if (enabled) 1f else 0.5f)
          .pressTone(pillShape, enabled = enabled && (state == ConfirmState.Rest || asking), role = Role.Button, onClick = ::press)
          .semantics { contentDescription = label; stateDescription = if (asking) "expanded" else "collapsed" },
        contentAlignment = Alignment.Center,
      ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
          Box(Modifier.glyphLayer(state.showsIcon())) { glyph(asking, ink, Modifier.size(20.dp)) }
          ArcSpinner(state == ConfirmState.Working, ink, Modifier.size(look.glyph).glyphLayer(state == ConfirmState.Working))
          Glyph("check", ink, Modifier.glyphLayer(state == ConfirmState.Done), size = 20.dp)
          Glyph("circle-alert", ink, Modifier.glyphLayer(state == ConfirmState.Failed), size = 18.dp)
        }
      }
    }
    // The question: the pill split in two, the answers' half growing out of the icon's side and gone before the pill folds.
    Box(
      Modifier
        .weight(1f)
        .fillMaxHeight()
        .graphicsLayer {
          val s = 0.5f + 0.5f * askIn
          scaleX = s
          alpha = askIn
          transformOrigin = TransformOrigin(0f, 0.5f)
        }
        .background(colors.background, RoundedCornerShape(topStart = corner, bottomStart = corner))
        .drawBehind {
          // The tail: a small square turned on its corner, at the half's edge, pointing back at the icon.
          val tail = 10.dp.toPx()
          val mid = this.size.height / 2f
          rotate(45f, pivot = Offset(0f, mid)) {
            drawRoundRect(colors.background, Offset(-tail / 2f, mid - tail / 2f), Size(tail, tail), CornerRadius(2.dp.toPx()))
          }
        },
    ) {
      Row(
        Modifier.fillMaxSize().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Answer("check", confirmLabel, toneInk, asking, 0, look.answerSize, colors.surfaceContainer, ::confirm)
        Answer("x", cancelLabel, colors.onSurfaceVariant, asking, 1, look.answerSize, colors.surfaceContainer, ::cancel)
      }
    }
  }
}

/** One round answer inside the question, a tone lighter than its half, coming into focus a little after the one before. */
@Composable
private fun Answer(icon: String, label: String, ink: Color, asking: Boolean, index: Int, size: Dp, fill: Color, onClick: () -> Unit) {
  val look = actionSettings()
  val shown by animateFloatAsState(
    if (asking) 1f else 0f,
    tween(if (asking) look.answerInMillis else 0, if (asking) look.answerDelayMillis + index * look.answerStepMillis else 0, ElasticEase.Soft),
    label = "answer",
  )
  Box(
    Modifier
      .requiredSize(size)
      .graphicsLayer { alpha = shown }
      .clip(CircleShape)
      .background(fill)
      .pressTone(CircleShape, enabled = asking, role = Role.Button, onClick = onClick)
      .then(if (asking) Modifier.semantics { contentDescription = label } else Modifier.clearAndSetSemantics {}),
    contentAlignment = Alignment.Center,
  ) { Glyph(icon, ink, size = 14.dp) }
}
