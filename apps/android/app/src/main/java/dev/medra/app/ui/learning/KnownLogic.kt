package dev.medra.app.ui.learning

import androidx.annotation.StringRes
import dev.medra.app.R
import dev.medra.app.data.Acted
import dev.medra.app.data.KnownItem
import dev.medra.app.data.KnownOrigin
import dev.medra.app.settings.RemovalKind

/** The kinds of item `GET /memory/about` sends (services/src/medra/memory/view.py, KINDS). */
object Known {
  const val FACT = "fact"
  const val PREFERENCE = "preference"
  const val NOTE = "note"
  const val PROPOSED = "proposal"
  const val NOTE_PROPOSAL = "note_proposal"
  const val PLACE = "place"
  val KINDS = listOf(FACT, PREFERENCE, NOTE, PROPOSED, NOTE_PROPOSAL, PLACE)

  const val CORRECT = "correct"
  const val INVALIDATE = "invalidate"
  const val RESTORE = "restore"
  const val FORGET = "forget"
  val ACTIONS = listOf(CORRECT, INVALIDATE, RESTORE, FORGET)

  const val HOLDS = "holds"
  const val LEARNED = "learned"
  const val INVALIDATED = "invalidated"
  const val WAITING = "proposed"
}

/** How the phone does one action on an item: its words and icon, and the way it is done. */
sealed interface MemoryAction {
  @get:StringRes val label: Int
  val icon: String

  /** Opens the item in place to write the person's words. */
  data class Edit(override val label: Int, override val icon: String) : MemoryAction

  /** Leaves the screen at once with Undo ([Removals]), and is sent when the Undo is over. */
  data class Remove(override val label: Int, override val icon: String, val removal: RemovalKind) : MemoryAction

  /** Sent at once. */
  data class Now(override val label: Int, override val icon: String) : MemoryAction

  /** Changed in another screen, where its whole choice is (a preference in Personalización). */
  data class Elsewhere(override val label: Int, override val icon: String) : MemoryAction
}

/**
 * The one rule for what the phone does with each action of each kind of item. The server says which actions an item
 * offers now (`actions`); this says how each is done. Null for a pair the phone does not do, which is then not shown.
 */
fun memoryAction(kind: String, action: String): MemoryAction? =
  when (action) {
    Known.CORRECT -> when (kind) {
      Known.NOTE, Known.FACT -> MemoryAction.Edit(R.string.learning_correct, "pencil")
      // A preference is a choice or a text with its own rules: it is changed where all of them are.
      Known.PREFERENCE -> MemoryAction.Elsewhere(R.string.known_change_preference, "sliders-horizontal")
      else -> null
    }
    Known.INVALIDATE -> if (kind == Known.NOTE) MemoryAction.Remove(R.string.known_invalidate, "circle-slash", RemovalKind.KnownLine) else null
    Known.FORGET -> when (kind) {
      Known.FACT -> MemoryAction.Remove(R.string.learning_forget, "eraser", RemovalKind.Fact)
      Known.PREFERENCE -> MemoryAction.Remove(R.string.learning_forget, "eraser", RemovalKind.Preference)
      else -> null
    }
    Known.RESTORE -> if (kind in setOf(Known.NOTE, Known.FACT, Known.PREFERENCE)) MemoryAction.Now(R.string.known_restore, "undo-2") else null
    else -> null
  }

/** What [item] offers on the phone: the server's actions now, each the way [memoryAction] says, in the server's order. */
fun actionsOf(item: KnownItem): List<Pair<String, MemoryAction>> = item.actions.mapNotNull { a -> memoryAction(item.kind, a)?.let { a to it } }

/** Where an item came from, in words: the resource and the name it takes (an agent's), when it takes one. */
fun originWords(origin: KnownOrigin?): Pair<Int, String?>? =
  when (origin?.kind) {
    "person" -> R.string.known_origin_person to null
    "agent" -> if (origin.agent.isNullOrBlank()) R.string.known_origin_agent_unnamed to null else R.string.known_origin_agent to origin.agent
    "conversation" -> R.string.known_origin_conversation to null
    "signal" -> R.string.known_origin_signal to null
    "proposal" -> R.string.known_origin_proposal to null
    "outside" -> R.string.known_origin_outside to null
    else -> null
  }

/** A place's line under its name: who named it, or why it waits. */
@StringRes
fun placeStatus(item: KnownItem): Int =
  when (item.says("status")) {
    "confirmed" -> R.string.place_named_by_you
    "named" -> R.string.place_named_by_medra
    "ask" -> R.string.place_asks
    else -> R.string.place_not_looked_up
  }

/** A place's name: its own, or, while it waits for one, what Medra guesses it is in words. */
fun placeName(item: KnownItem): Int? =
  when {
    item.text.isNotBlank() -> null
    item.says("category") == "home" -> R.string.place_home
    else -> R.string.place_unnamed
  }

/** The items of a section that hold (or are learned or waiting), and those that stopped holding, for its "Historial". */
fun holdingAndHistory(items: List<KnownItem>): Pair<List<KnownItem>, List<KnownItem>> = items.partition { it.state != Known.INVALIDATED }

/**
 * Whether what the server read back after [action] is what the person will see: a correction or a restore holds (a
 * correction of a fact with their words), an invalidation or a forget no longer holds.
 */
fun readBackShows(action: String, kind: String, sent: String?, back: Acted): Boolean {
  val item = back.item
  return when (action) {
    Known.CORRECT -> item != null && item.state == Known.HOLDS && (kind != Known.FACT || sent == null || item.text == sent.trim().split(Regex("\\s+")).joinToString(" "))
    Known.RESTORE -> item != null && item.state == Known.HOLDS
    else -> item == null || item.state != Known.HOLDS
  }
}
