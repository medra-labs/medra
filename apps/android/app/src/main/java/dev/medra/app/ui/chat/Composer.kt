package dev.medra.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import dev.medra.app.R
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.components.IconSwap
import dev.medra.app.ui.fields.GlideEase
import dev.medra.app.ui.fields.LocalFieldSettings
import dev.medra.app.ui.fields.Liquid
import dev.medra.app.ui.fields.SoftEase
import dev.medra.app.ui.fields.barActive
import dev.medra.app.ui.fields.buttonTakesTouch
import dev.medra.app.ui.fields.dropInset
import dev.medra.app.ui.fields.dropShift
import dev.medra.app.ui.fields.rememberDictation
import dev.medra.app.ui.fields.sendEnabled
import dev.medra.app.ui.fields.sendsOnEnter
import dev.medra.app.ui.fields.withDictation
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import kotlin.math.roundToInt

/**
 * The bar where the person writes (elastic-ui's ChatComposer). At rest the pill and the send button are one shape. While
 * the person writes, has written, or an answer is on its way, the pill makes room and the button pulls out of it like a
 * drop, joined by a liquid neck, its arrow coming into focus after it. The one button turns from send into stop while an
 * answer is written; while one is, the hint says the person can still write, and what they send waits above the bar for the agent
 * (ChatScreen, QueuedLines). The bar grows with the text up to a number of lines, then scrolls inside. Enter sends, Shift+Enter
 * starts a line. The microphone sits inside the pill while there is nothing written. The tray lifts a tone on focus. What
 * was typed stays in the bar through the answer.
 */
@Composable
fun Composer(
  working: Boolean,
  onSend: (String) -> Boolean,
  onStop: () -> Unit,
  modifier: Modifier = Modifier,
  hint: String = stringResource(R.string.ask),
  refill: Refill? = null,
  writeAtStart: Boolean = false,
  /** Opens the picker for a file to attach; null shows no paperclip. */
  onAttach: (() -> Unit)? = null,
) {
  var text by rememberSaveable { mutableStateOf("") }
  var focused by remember { mutableStateOf(false) }
  val settings = LocalFieldSettings.current
  // Read here, not inside the arrow's condition: a composition local read in a branch shifted the groups and recreated the text field the moment it took focus.
  val idleSend = LocalChatSettings.current.idleSend
  val motion = LocalMotion.current
  val colors = MaterialTheme.colorScheme
  val density = LocalDensity.current
  val send = { if (onSend(text.trim())) text = "" }
  val ready = text.isNotBlank()
  val active = barActive(focused, ready, working)
  // One progress for the bar making room and the button pulling out: they move together on the glide curve.
  val pull by animateFloatAsState(if (active) 1f else 0f, tween(settings.millis(settings.pullMillis, motion), easing = GlideEase), label = "pull")
  // The arrow waits for the button to be out on its way in, and goes at once on its way out.
  val arrowIn = tween<Float>(settings.millis(settings.arrowInMillis, motion), settings.millis(settings.arrowDelayMillis, motion), SoftEase)
  val arrowOut = tween<Float>(settings.millis(settings.arrowOutMillis, motion), easing = SoftEase)
  val arrow by animateFloatAsState(if (active) (if (sendEnabled(ready, working)) 1f else idleSend) else 0f, if (active) arrowIn else arrowOut, label = "arrow")
  val fill by animateColorAsState(if (focused) colors.surfaceContainer else colors.surfaceVariant, tween(settings.millis(settings.liftMillis, motion), easing = SoftEase), label = "tray")
  val focus = remember { FocusRequester() }
  val keyboard = LocalSoftwareKeyboardController.current
  val dictation = rememberDictation { text = withDictation(text, it) }
  // A new conversation opens ready to write (opensWritingIn), once: coming back to it, or turning the phone, leaves the keyboard as it was.
  var started by rememberSaveable { mutableStateOf(false) }
  LaunchedEffect(writeAtStart) {
    if (writeAtStart && !started) {
      started = true
      runCatching { focus.requestFocus() }
      keyboard?.show()
    }
  }
  // Lines taken back from the queue come into the bar after what is already written, ready to change.
  LaunchedEffect(refill?.key) {
    val back = refill ?: return@LaunchedEffect
    text = listOf(text.trim(), back.text).filter { it.isNotEmpty() }.joinToString("\n")
    runCatching { focus.requestFocus() }
  }
  val bar = with(density) { settings.barHeight.toPx() }
  val radius = with(density) { settings.barRadius.toPx() }
  val gap = with(density) { settings.dropGap.toPx() }
  val tuck = with(density) { settings.dropTuck.toPx() }
  Liquid(
    fill,
    modifier.fillMaxWidth(),
    shapes = {
      // The pill gives up the button's room as it pulls out, and the button sits at the bottom, whatever the pill's height.
      val room = dropInset(pull, bar, gap)
      drawRoundRect(fill, Offset.Zero, Size(size.width - room, size.height), CornerRadius(radius))
      drawCircle(fill, bar / 2f, Offset(size.width - bar / 2f + dropShift(pull, tuck), size.height - bar / 2f))
    },
  ) {
    Row(
      // The whole pill takes the touch, not only the line of text, so a tap anywhere on the bar writes (the mic keeps its own).
      Modifier.fillMaxWidth().endRoom { dropInset(pull, bar, gap) }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { focus.requestFocus(); keyboard?.show() }
        .heightIn(min = settings.barHeight).padding(start = if (onAttach != null) 4.dp else 20.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      // The paperclip at the start of the pill, on the line the text starts on.
      if (onAttach != null) {
        val label = stringResource(R.string.attach_file)
        Box(Modifier.align(Alignment.Bottom).size(settings.barHeight).clip(CircleShape).pressTone(CircleShape, onClick = onAttach).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
          lucide("paperclip")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
        }
      }
      Box(Modifier.weight(1f).heightIn(min = settings.barHeight), contentAlignment = Alignment.CenterStart) {
        // The text keeps the same room from the pill's end as from its start, or it runs into the rounded end once the mic goes.
        Box(Modifier.padding(top = 14.dp, bottom = 14.dp, end = 20.dp)) {
          if (text.isEmpty()) FadingText(hint, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
          BasicTextField(
            text,
            { text = it },
            Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused }.onPreviewKeyEvent {
              val enter = it.key == Key.Enter && it.type == KeyEventType.KeyDown
              if (enter && sendsOnEnter(it.isShiftPressed)) { send(); true } else false
            },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.onSurface),
            maxLines = settings.maxLines,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
          )
        }
      }
      // The microphone is inside the pill while there is nothing written and no answer on its way.
      AnimatedVisibility(settings.voice && dictation.available && text.isEmpty() && !working, enter = fadeIn(tween(settings.millis(settings.liftMillis, motion))), exit = fadeOut(tween(settings.millis(settings.liftMillis, motion)))) {
        val label = stringResource(R.string.speak)
        Box(Modifier.size(settings.barHeight).clip(CircleShape).pressTone(CircleShape, onClick = dictation.start).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
          lucide("mic")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
        }
      }
    }
    val label = stringResource(if (working) R.string.stop else R.string.send)
    // Under the pill's end at rest, so the two read as one; out beside it once active.
    // A disabled clickable still takes the touch and hides what is under it, and at rest this button lies over the mic and the
    // end of the text. It only takes touches while it can act.
    val canAct = buttonTakesTouch(active, ready, working)
    Box(
      Modifier.align(Alignment.BottomEnd).offset { IntOffset(dropShift(pull, tuck).roundToInt(), 0) }.size(settings.barHeight).clip(CircleShape)
        .then(if (canAct) Modifier.pressTone(CircleShape, onClick = { if (working) onStop() else send() }) else Modifier)
        .semantics { contentDescription = label },
      contentAlignment = Alignment.Center,
    ) {
      IconSwap(working, Modifier.alpha(arrow)) { stopping ->
        lucide(if (stopping) "square" else "arrow-up")?.let { Icon(it, null, Modifier.size(if (stopping) 18.dp else 24.dp), tint = colors.onSurface) }
      }
    }
  }
}

/** Text handed back to the bar, once per [key]. */
data class Refill(val key: Long, val text: String)

/** Takes [room] from the end of what is measured, without changing the width it reports, so the pill can follow it. */
private fun Modifier.endRoom(room: () -> Float): Modifier = layout { measurable, constraints ->
  val taken = room().roundToInt().coerceIn(0, constraints.maxWidth)
  val width = (constraints.maxWidth - taken).coerceAtLeast(0)
  val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
  layout(constraints.maxWidth, placeable.height) { placeable.place(0, 0) }
}
