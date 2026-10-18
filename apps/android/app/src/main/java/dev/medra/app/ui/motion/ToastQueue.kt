package dev.medra.app.ui.motion

/** A short message that arrives and goes by itself: "Copied", a connection that dropped. */
data class Toast(
  val id: Long,
  val title: String,
  val description: String? = null,
  val action: ToastAction? = null,
  /** How long it stays on screen once it is there; null takes the Toaster's. [Long.MAX_VALUE] keeps it until dismissed. */
  val durationMillis: Long? = null,
)

data class ToastAction(val label: String, val onClick: () -> Unit)

/**
 * The queue as it reaches the screen (elastic-ui's Toaster, apart from any drawing). Nothing ever overlaps: toasts come in
 * one at a time, each once the one before has nearly arrived ([entryGapMillis]) and never while one is fading out
 * ([exitMillis]), since sliding in over a toast that is on its way out is an overlap. Past [max] on screen the oldest is
 * retired as the new one arrives, and it does not hold the next one back.
 */
class ToastQueue(private val max: Int = 3, private val entryGapMillis: Long = 300, private val exitMillis: Long = 460) {
  private var all: List<Toast> = emptyList()
  private var nextEntryAt = 0L

  /** What is on screen now, oldest first. */
  var displayed: List<Toast> = emptyList()
    private set

  /** Adds a toast to the queue. [sync] puts it on screen when it is its turn. */
  fun show(toast: Toast) {
    all = all + toast
  }

  /** Takes a toast away, from the screen or from the queue. */
  fun dismiss(id: Long) {
    all = all.filter { it.id != id }
  }

  /**
   * Brings the screen in line with the queue at [now]. Returns when to call again, or null when nothing is waiting: a toast
   * that has to wait for the one before it to arrive or to leave.
   */
  fun sync(now: Long): Long? {
    val ids = all.map { it.id }.toSet()
    val kept = displayed.filter { it.id in ids }
    val left = displayed.filter { it.id !in ids }
    if (left.isNotEmpty()) nextEntryAt = maxOf(nextEntryAt, now + exitMillis)
    val onScreen = kept.map { it.id }.toMutableSet()
    val waiting = all.filter { it.id !in onScreen }.toMutableList()
    if (waiting.isNotEmpty() && now >= nextEntryAt) {
      onScreen += waiting.removeAt(0).id
      nextEntryAt = now + entryGapMillis
    }
    val next = all.filter { it.id in onScreen }.toMutableList()
    while (next.size > max) {
      // The oldest is retired as the new one comes in: it leaves from the screen at once, so the next does not wait for it.
      val oldest = next.removeAt(0)
      all = all.filter { it.id != oldest.id }
    }
    displayed = next
    return if (waiting.isEmpty()) null else nextEntryAt
  }
}
