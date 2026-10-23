package dev.medra.app.ui.learning

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.medra.app.learning.Ask
import dev.medra.app.learning.PhonePermission
import dev.medra.app.learning.Permissions

/**
 * Walks the person through Android's side of turning something on: each permission it needs, one after another, by the
 * system's question or the system's settings page for it ([Permissions.next]). When every step was taken (granted or not)
 * [onDone] runs, and the caller reads what was granted; nothing is asked twice in one walk, so a No ends it.
 */
class PermissionFlow internal constructor(private val start: (List<String>, () -> Unit) -> Unit) {
  /** Asks for [needs] (the server's names), then runs [then]. */
  fun ask(needs: List<String>, then: () -> Unit) = start(needs, then)
}

@Composable
fun rememberPermissionFlow(): PermissionFlow {
  val context = LocalContext.current
  var queue by remember { mutableStateOf<List<PhonePermission>>(emptyList()) }
  var then by remember { mutableStateOf<(() -> Unit)?>(null) }
  var asked by remember { mutableStateOf<Set<String>>(emptySet()) }
  // A settings page was opened: the walk goes on when the person comes back to Medra.
  var away by remember { mutableStateOf(false) }
  lateinit var step: () -> Unit
  val runtime = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { step() }
  step = step@{
    while (queue.isNotEmpty()) {
      val next = Permissions.next(context, queue.first())
      val key = "${queue.first().id}:${(next as? Ask.Runtime)?.names?.joinToString() ?: "screen"}"
      if (next == null || key in asked) { queue = queue.drop(1); continue }
      asked = asked + key
      when (next) {
        is Ask.Runtime -> runtime.launch(next.names.toTypedArray())
        is Ask.Screen -> {
          away = true
          try { context.startActivity(next.intent) } catch (_: ActivityNotFoundException) {
            runCatching { context.startActivity(next.fallback) }.onFailure { away = false; queue = queue.drop(1); return@step step() }
          }
        }
      }
      return@step
    }
    val done = then
    then = null
    asked = emptySet()
    done?.invoke()
  }
  LifecycleResumeEffect(Unit) {
    if (away) { away = false; step() }
    onPauseOrDispose {}
  }
  return remember {
    PermissionFlow { needs, after ->
      queue = needs.mapNotNull { PhonePermission.of(it) }.distinct()
      then = after
      asked = emptySet()
      step()
    }
  }
}
