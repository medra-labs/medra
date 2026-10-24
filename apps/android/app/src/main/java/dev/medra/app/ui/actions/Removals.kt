package dev.medra.app.ui.actions

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.medra.app.R
import dev.medra.app.settings.RemovalKind
import dev.medra.app.settings.RemovalSettings
import dev.medra.app.settings.RemovalWay
import dev.medra.app.ui.motion.ToastAction
import dev.medra.app.ui.motion.ToastHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * How one kind of removal or change is confirmed and what it says: its [way], the words of its toast or its question
 * ([words], with the thing's name as `%1$s`), and what goes with it or stays ([detail]), said under them. One table for
 * every kind, so the same kind never asks in one place and undoes in another.
 */
data class RemovalPlan(val kind: RemovalKind, val way: RemovalWay, @StringRes val words: Int, @StringRes val detail: Int?)

/** The plan of [kind] under [settings]: the one place that decides how each kind is confirmed and what it says. */
fun removalPlan(kind: RemovalKind, settings: RemovalSettings = RemovalSettings()): RemovalPlan {
  val way = when (kind) {
    in settings.asks -> RemovalWay.Ask
    in settings.reverts -> RemovalWay.Revert
    else -> RemovalWay.Undo
  }
  val (words, detail) = when (kind) {
    RemovalKind.Conversation -> R.string.removed_conversation to R.string.removed_conversation_detail
    RemovalKind.App -> R.string.removed_app to R.string.removed_app_detail
    RemovalKind.Agent -> R.string.removed_agent to R.string.removed_agent_detail
    RemovalKind.Routine -> R.string.removed_routine to R.string.removed_routine_detail
    RemovalKind.AgentPaused -> R.string.removed_pause to R.string.removed_pause_detail
    // What a tool wrote says itself under the words: the line as it was added.
    RemovalKind.NoteWritten -> R.string.changed_note to null
    RemovalKind.MemoryLine -> R.string.remove_memory_line_ask to R.string.remove_memory_line_detail
    RemovalKind.Connection -> R.string.remove_connection_ask to R.string.remove_connection_detail
    RemovalKind.Attachment -> R.string.removed_attachment to R.string.removed_attachment_detail
    // Going back is a version of its own; the data is never part of it.
    RemovalKind.AppRestored -> R.string.app_restored to R.string.app_restored_detail
    // Forgotten is not learned again, until the person allows it in "Lo que sé de ti".
    RemovalKind.Fact -> R.string.removed_fact to R.string.removed_fact_detail
    RemovalKind.FactKind -> R.string.removed_fact_kind to R.string.removed_fact_detail
    // A whole note: no agent or app reads it any more, and the server keeps a copy in its memory folder.
    RemovalKind.Note -> R.string.removed_note to R.string.removed_note_detail
    // Not deleted: it stays in the note's history, out of the agents' sight, and can be brought back.
    RemovalKind.KnownLine -> R.string.removed_known_line to R.string.removed_known_line_detail
    RemovalKind.Preference -> R.string.removed_preference to R.string.removed_preference_detail
    // Answered with Undo like a removal: nothing reaches the note until the toast's time is over.
    RemovalKind.ProposalAccepted -> R.string.proposal_accepted to R.string.proposal_accepted_detail
    RemovalKind.ProposalRejected -> R.string.proposal_rejected to R.string.proposal_rejected_detail
    RemovalKind.Place -> R.string.removed_place to R.string.removed_place_detail
  }
  return RemovalPlan(kind, way, words, detail)
}

/**
 * Deleting and changing things with Undo instead of a second confirmation (docs/DECISIONS.md, "Undo instead of asking
 * twice"). Every removal and undoable change of the phone goes through here, by its kind's plan ([removalPlan]):
 *
 * - [remove], for a kind whose way is [RemovalWay.Undo]: the thing leaves the screen at once ([hide]), a toast says what
 *   went with Undo, and only when the toast's time is over is it removed for good ([commit]). Undo puts it back ([restore])
 *   and nothing reaches the server. A commit that fails puts it back too, and says so.
 * - [made], for a kind whose way is [RemovalWay.Revert]: the change is done already; a toast says so with Undo, which runs
 *   [revert], and says so when that fails.
 * - A kind that asks ([RemovalWay.Ask]) is refused by both: its screen asks with the plan's words and removes it itself.
 *
 * It lives as long as the app's process, not a screen, so leaving the screen (an app's own task that closes on delete)
 * neither loses the Undo nor stops the removal.
 */
class Removals(
  private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
  var settings: RemovalSettings = RemovalSettings(),
  private val clock: () -> Long = System::currentTimeMillis,
) {
  /** One toast with Undo: what it says, until when Undo is offered, and what Undo does. */
  data class Pending(val id: Long, val kind: RemovalKind, val title: String, val detail: String?, val until: Long)

  private val _pending = MutableStateFlow<List<Pending>>(emptyList())
  val pending: StateFlow<List<Pending>> = _pending

  /** Said once when a removal could not be made or a change could not be undone, for the toasts to show. */
  private val _failures = MutableSharedFlow<RemovalKind>(extraBufferCapacity = 4)
  val failures: SharedFlow<RemovalKind> = _failures

  private val undos = HashMap<Long, () -> Unit>()
  private var next = 1L

  /**
   * Removes something of [kind] now, with Undo: [title] and [detail] are the toast's words. Returns the removal's id, or
   * null when [kind] is not removed this way and nothing was done.
   */
  fun remove(kind: RemovalKind, title: String, detail: String?, hide: () -> Unit, restore: () -> Unit, commit: suspend () -> Boolean): Long? {
    if (removalPlan(kind, settings).way != RemovalWay.Undo) return null
    val id = next++
    hide()
    val job: Job = scope.launch {
      delay(settings.undoMillis)
      undos.remove(id)
      _pending.update { list -> list.filterNot { it.id == id } }
      val ok = withContext(NonCancellable) { runCatching { commit() }.getOrDefault(false) }
      if (!ok) {
        restore()
        _failures.tryEmit(kind)
      }
    }
    offer(id, kind, title, detail) {
      job.cancel()
      restore()
    }
    return id
  }

  /** A change of [kind] was made: a toast says so with Undo, which runs [revert]. Null when [kind] is not undone this way. */
  fun made(kind: RemovalKind, title: String, detail: String?, revert: suspend () -> Boolean): Long? {
    if (removalPlan(kind, settings).way != RemovalWay.Revert) return null
    val id = next++
    val expiry = scope.launch {
      delay(settings.undoMillis)
      undos.remove(id)
      _pending.update { list -> list.filterNot { it.id == id } }
    }
    offer(id, kind, title, detail) {
      expiry.cancel()
      scope.launch { if (!withContext(NonCancellable) { runCatching { revert() }.getOrDefault(false) }) _failures.tryEmit(kind) }
    }
    return id
  }

  private fun offer(id: Long, kind: RemovalKind, title: String, detail: String?, undo: () -> Unit) {
    undos[id] = undo
    _pending.update { it + Pending(id, kind, title, detail, clock() + settings.undoMillis) }
  }

  /** The person tapped Undo. False when its time was over already. */
  fun undo(id: Long): Boolean {
    val undo = undos.remove(id) ?: return false
    _pending.update { list -> list.filterNot { it.id == id } }
    undo()
    return true
  }

  companion object {
    /** The app's removals, shared by every screen and both activities. */
    val shared: Removals by lazy { Removals() }
  }
}

/**
 * The toasts of the removals and changes that can still be undone, each with Undo, shown by [host], and a toast when one
 * could not be made or undone. Both activities draw it, so an app deleted from its own task offers Undo on the home.
 */
@Composable
fun UndoToasts(host: ToastHost, removals: Removals = Removals.shared) {
  val pending by removals.pending.collectAsStateWithLifecycle()
  val shown = remember { HashMap<Long, Long>() }
  val undo = stringResource(R.string.change_undo)
  val context = LocalContext.current
  LaunchedEffect(pending) {
    for (p in pending) {
      if (p.id in shown) continue
      val left = (p.until - System.currentTimeMillis()).coerceAtLeast(1)
      shown[p.id] = host.show(p.title, p.detail, ToastAction(undo) { removals.undo(p.id) }, durationMillis = left)
    }
    shown.keys.filter { id -> pending.none { it.id == id } }.forEach { id -> shown.remove(id)?.let(host::dismiss) }
  }
  LaunchedEffect(removals) {
    removals.failures.collect { kind ->
      host.show(context.getString(if (removalPlan(kind, removals.settings).way == RemovalWay.Revert) R.string.revert_failed else R.string.removal_failed))
    }
  }
}
