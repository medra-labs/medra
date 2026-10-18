package dev.medra.app.ui.motion

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.settings.ToastPosition
import dev.medra.app.settings.ToastSettings
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * Where messages are sent from anywhere in the app. The [Toaster] that shows them reads it. A message that arrives (a copy
 * that worked, a connection that dropped) goes here, and not into an ad hoc bar of its own.
 */
class ToastHost(private val settings: ToastSettings = ToastSettings(), private val clock: () -> Long = SystemClock::uptimeMillis) {
  private val queue = ToastQueue(settings.max)
  private var nextId = 1L

  /** Bumped by every change, so the Toaster knows to bring the screen in line. */
  internal var revision by mutableLongStateOf(0L)
    private set

  internal var displayed by mutableStateOf<List<Toast>>(emptyList())
    private set

  val defaultDurationMillis: Long get() = settings.durationMillis

  /** Shows a message and returns its id, to take it away early. */
  fun show(title: String, description: String? = null, action: ToastAction? = null, durationMillis: Long? = null): Long {
    val id = nextId++
    queue.show(Toast(id, title, description, action, durationMillis))
    revision++
    return id
  }

  fun dismiss(id: Long) {
    queue.dismiss(id)
    revision++
  }

  /** Asks the Toaster to look at the queue again: a waiting toast may have its turn now. */
  internal fun poke() {
    revision++
  }

  internal fun sync(): Long? = queue.sync(clock()).also { displayed = queue.displayed }
}

val LocalToasts = staticCompositionLocalOf<ToastHost?> { null }

/** One toast being drawn: it stays composed after it leaves, until its exit has played. */
private class Shown(val toast: Toast) {
  val visible = MutableTransitionState(false).apply { targetState = true }
}

/**
 * Messages that arrive and go (elastic-ui's Toaster). Each arrives from past the screen's edge while the others make room,
 * and leaves by fading out at once and then folding its place away, so nothing is squeezed while it goes. They come in
 * one at a time and never overlap. A finger on them holds their clocks. Screen readers hear each as it is added.
 */
@Composable
fun Toaster(host: ToastHost, settings: ToastSettings = ToastSettings(), modifier: Modifier = Modifier) {
  val motion = LocalMotion.current
  val look = LocalContainerMotion.current
  val shown = remember { mutableStateListOf<Shown>() }
  var held by remember { mutableStateOf(false) }
  val top = settings.position == ToastPosition.Top

  // Brings the screen in line with the queue, and again when a waiting toast has its turn.
  LaunchedEffect(host) {
    snapshotFlow { host.revision }.collectLatest {
      val wake = host.sync()
      val ids = host.displayed.map { it.id }.toSet()
      host.displayed.filter { t -> shown.none { it.toast.id == t.id } }.forEach { shown += Shown(it) }
      shown.forEach { if (it.toast.id !in ids) it.visible.targetState = false }
      if (wake != null) {
        delay((wake - SystemClock.uptimeMillis()).coerceAtLeast(0))
        host.poke()
      }
    }
  }

  Column(
    modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp).pointerInput(Unit) {
      awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        held = true
        waitForUpOrCancellation(PointerEventPass.Initial)
        held = false
      }
    },
    verticalArrangement = if (top) Arrangement.Top else Arrangement.Bottom,
  ) {
    // The newest sits nearest the edge it came from.
    val order = if (top) shown.asReversed() else shown
    order.forEach { item ->
      androidx.compose.runtime.key(item.toast.id) {
        val toast = item.toast
        LaunchedEffect(item.visible.currentState, item.visible.isIdle) {
          if (!item.visible.targetState && item.visible.isIdle && !item.visible.currentState) shown.remove(item)
        }
        // Each toast has its own clock, held while a finger is on the toasts.
        var remaining by remember { mutableLongStateOf(toast.durationMillis ?: host.defaultDurationMillis) }
        LaunchedEffect(held, item.visible.targetState) {
          if (held || !item.visible.targetState || remaining == Long.MAX_VALUE) return@LaunchedEffect
          val started = SystemClock.uptimeMillis()
          try {
            delay(remaining)
            host.dismiss(toast.id)
          } finally {
            remaining = (remaining - (SystemClock.uptimeMillis() - started)).coerceAtLeast(0)
          }
        }
        val enter = motion.tweenOrSnap<Float>(motion.openMillis, 0, EaseEmphasized)
        AnimatedVisibility(
          visibleState = item.visible,
          enter = fadeIn(enter) + slideInVertically(motion.tweenOrSnap(motion.openMillis, 0, EaseEmphasized)) { (it * look.toastTravel * (if (top) -1 else 1)).toInt() },
          // It fades at once, keeping its room, and its place folds away only then.
          exit = fadeOut(motion.tweenOrSnap(look.contentOutMillis, 0, LinearEasing)) +
            shrinkVertically(motion.tweenOrSnap(motion.closeMillis, look.contentOutMillis, EaseEmphasized), shrinkTowards = if (top) Alignment.Top else Alignment.Bottom),
        ) {
          // The space between toasts is each one's own padding, on the side away from the edge, so it folds away with it.
          Box(Modifier.padding(top = if (top) 0.dp else 8.dp, bottom = if (top) 8.dp else 0.dp)) { ToastCard(toast) { host.dismiss(toast.id) } }
        }
      }
    }
  }
}

@Composable
private fun ToastCard(toast: Toast, onDismiss: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Surface(
    Modifier.fillMaxWidth().widthIn(max = 420.dp).semantics { liveRegion = LiveRegionMode.Polite },
    shape = RoundedCornerShape(16.dp),
    color = colors.surfaceContainer,
    border = BorderStroke(1.dp, colors.outlineVariant),
  ) {
    Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      Column(Modifier.weight(1f).padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(toast.title, style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
        toast.description?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
        toast.action?.let { action ->
          Text(
            action.label,
            Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button) { action.onClick(); onDismiss() }.padding(vertical = 14.dp),
            style = MaterialTheme.typography.labelLarge,
            color = colors.secondary,
          )
        }
      }
      val dismiss = stringResource(R.string.dismiss)
      Box(Modifier.size(48.dp).offset(y = (-6).dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = dismiss, onClick = onDismiss), contentAlignment = Alignment.Center) {
        lucide("x")?.let { Icon(it, dismiss, Modifier.size(14.dp), tint = colors.outline) }
      }
    }
  }
}
