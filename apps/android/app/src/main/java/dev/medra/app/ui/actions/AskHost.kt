package dev.medra.app.ui.actions

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow

/** A question that is out and can be taken back: where it is on the window, and how to take it back. */
class AskHandle(val bounds: () -> Rect, val dismiss: () -> Unit)

/**
 * The question of a [ConfirmButton] is taken back by a touch anywhere else (the reference listens for `pointerdown` on the
 * document). A touch inside the question is not elsewhere. Only one question is out at a time.
 */
class AskHost {
  private var current: AskHandle? = null

  fun open(handle: AskHandle) {
    current?.takeIf { it !== handle }?.dismiss()
    current = handle
  }

  fun close(handle: AskHandle) {
    if (current === handle) current = null
  }

  /** A press at [point], in window coordinates. */
  fun touched(point: Offset) {
    val handle = current ?: return
    if (!handle.bounds().contains(point)) handle.dismiss()
  }
}

val LocalAskHost = staticCompositionLocalOf<AskHost?> { null }

/**
 * Wraps a screen so the questions in it are taken back by a touch elsewhere. It looks at touches first and leaves them
 * alone, so whatever was touched still gets its press.
 */
@Composable
fun AskHostScope(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  val host = remember { AskHost() }
  var origin by remember { mutableStateOf(Offset.Zero) }
  CompositionLocalProvider(LocalAskHost provides host) {
    Box(
      modifier
        .onGloballyPositioned { origin = it.positionInWindow() }
        .pointerInput(host) {
          awaitPointerEventScope {
            while (true) {
              val event = awaitPointerEvent(PointerEventPass.Initial)
              if (event.type == PointerEventType.Press) event.changes.firstOrNull()?.let { host.touched(origin + it.position) }
            }
          }
        },
    ) { content() }
  }
}
