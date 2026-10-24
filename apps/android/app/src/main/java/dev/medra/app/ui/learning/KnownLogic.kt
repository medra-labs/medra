package dev.medra.app.ui.learning

import androidx.annotation.StringRes
import dev.medra.app.R
import dev.medra.app.data.Acted
import dev.medra.app.data.Decided
import dev.medra.app.data.KnownItem
import dev.medra.app.data.KnownOrigin
import dev.medra.app.settings.RemovalKind
import kotlinx.serialization.json.JsonPrimitive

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
  /** A place the person says is not a place: Medra stops asking about it. */
  const val NOT_PLACE = "not_place"
  val ACTIONS = listOf(CORRECT, INVALIDATE, RESTORE, FORGET, NOT_PLACE)

  /**
   * The person's answers to a proposal for their notes. They are not actions of the view (the server lists none for a
   * proposal): they go to `POST /memory/proposals/{id}/accept|reject`, and [ACCEPT_EDITED] is an accept with their words.
   */
  const val ACCEPT = "accept"
  const val ACCEPT_EDITED = "accept_edited"
  const val REJECT = "reject"
  val ANSWERS = listOf(ACCEPT, ACCEPT_EDITED, REJECT)

  /** What a proposal does to its note (services/src/medra/memory/proposals.py, OPS). */
  const val ADD = "add"
  const val UPDATE = "update"
  val OPS = listOf(ADD, UPDATE, INVALIDATE)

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

  /**
   * The person's answer to a proposal: it leaves the screen at once with Undo ([Removals], [removal]) and [answer] is sent
   * when the Undo is over. An edited accept is an [Edit] first, then an accept with the person's words.
   */
  data class Decide(override val label: Int, override val icon: String, val removal: RemovalKind, val answer: String) : MemoryAction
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
      // The person's own name for a place; one of its options is a tap of its own ([placeChoices]).
      Known.PLACE -> MemoryAction.Edit(R.string.place_rename, "pencil")
      else -> null
    }
    Known.NOT_PLACE -> if (kind == Known.PLACE) MemoryAction.Now(R.string.place_not_a_place, "map-pin-off") else null
    Known.INVALIDATE -> if (kind == Known.NOTE) MemoryAction.Remove(R.string.known_invalidate, "circle-slash", RemovalKind.KnownLine) else null
    Known.FORGET -> when (kind) {
      Known.FACT -> MemoryAction.Remove(R.string.learning_forget, "eraser", RemovalKind.Fact)
      Known.PREFERENCE -> MemoryAction.Remove(R.string.learning_forget, "eraser", RemovalKind.Preference)
      Known.PLACE -> MemoryAction.Remove(R.string.learning_forget, "eraser", RemovalKind.Place)
      else -> null
    }
    Known.RESTORE -> if (kind in setOf(Known.NOTE, Known.FACT, Known.PREFERENCE)) MemoryAction.Now(R.string.known_restore, "undo-2") else null
    Known.ACCEPT -> if (kind == Known.NOTE_PROPOSAL) MemoryAction.Decide(R.string.proposal_accept, "check", RemovalKind.ProposalAccepted, Known.ACCEPT) else null
    Known.ACCEPT_EDITED -> if (kind == Known.NOTE_PROPOSAL) MemoryAction.Edit(R.string.proposal_edit_accept, "pencil") else null
    Known.REJECT -> if (kind == Known.NOTE_PROPOSAL) MemoryAction.Decide(R.string.proposal_reject, "x", RemovalKind.ProposalRejected, Known.REJECT) else null
    else -> null
  }

/**
 * The answers a proposal waiting for the person takes: accept, accept with their words, reject. A line that no longer
 * holds has no new words to edit, so it is only accepted or rejected. Nothing for any other item, or a decided proposal.
 */
fun answersOf(item: KnownItem): List<String> =
  if (item.kind != Known.NOTE_PROPOSAL || item.state != Known.WAITING) emptyList()
  else if (item.says("op") == Known.INVALIDATE) listOf(Known.ACCEPT, Known.REJECT)
  else Known.ANSWERS

/**
 * What [item] offers on the phone: the server's actions now and, for a proposal, the person's answers ([answersOf]), each
 * the way [memoryAction] says, in that order.
 */
fun actionsOf(item: KnownItem): List<Pair<String, MemoryAction>> = (item.actions + answersOf(item)).mapNotNull { a -> memoryAction(item.kind, a)?.let { a to it } }

/**
 * A proposal for the person's notes as the phone shows it: what it does in words ([op]), the note, the line it changes
 * ([old], struck through) and the line it would write ([new]), why, whether it came from something read outside (web,
 * mail, notifications: [untrusted]) and the conversation it came from, which opens.
 */
data class ProposalShown(
  @StringRes val op: Int,
  val note: String,
  val old: String?,
  val new: String?,
  val reason: String?,
  val untrusted: Boolean,
  val conversation: String?,
  val agent: String?,
)

/** How [item], a proposal, is shown: the one rule for its three ops, add, update and invalidate. Null for any other item. */
fun proposalShown(item: KnownItem): ProposalShown? {
  if (item.kind != Known.NOTE_PROPOSAL) return null
  val line = item.says("line")?.takeIf { it.isNotBlank() }
  val new = item.says("new")?.takeIf { it.isNotBlank() }
  val (words, old, written) = when (item.says("op")) {
    Known.ADD -> Triple(R.string.proposal_op_add, null, new ?: item.text)
    Known.UPDATE -> Triple(R.string.proposal_op_update, line, new ?: item.text)
    Known.INVALIDATE -> Triple(R.string.proposal_op_invalidate, line ?: item.text, null)
    else -> return null
  }
  val conversation = item.origin?.takeIf { it.kind == "conversation" }?.id?.takeIf { it.isNotBlank() }
  return ProposalShown(words, item.says("note").orEmpty(), old, written, item.says("reason")?.takeIf { it.isNotBlank() }, item.says("untrusted") == "true", conversation, item.origin?.agent)
}

/** Words as the server keeps a line: runs of spaces and line breaks made one space. */
fun oneSpaced(text: String): String = text.trim().split(Regex("\\s+")).joinToString(" ")

/**
 * Whether what the server answered to [answer] is what the person will see: a rejected proposal is rejected; an accepted
 * one is accepted and its note shows it (the line holds, with the person's [sent] words when they edited it; a line that
 * no longer holds is out of the note).
 */
fun decisionShows(answer: String, op: String?, sent: String?, back: Decided): Boolean {
  if (answer == Known.REJECT) return back.proposal.state == "rejected"
  if (back.proposal.state != "accepted") return false
  val item = back.item
  if (op == Known.INVALIDATE) return item == null || item.state != Known.HOLDS
  return item != null && item.state == Known.HOLDS && (sent == null || oneSpaced(sent) in (back.proposal.applied ?: item.text))
}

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
    "not_place" -> R.string.place_said_not_a_place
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

/** One of the options a place offers to tap: the server takes it back by its [ref]. */
data class PlaceChoice(val ref: String, val name: String)

/** The options a place offers to tap (its best candidates, or "home"), in the server's order; none for any other item. */
fun placeChoices(item: KnownItem): List<PlaceChoice> {
  if (item.kind != Known.PLACE) return emptyList()
  val choices = item.context["choices"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
  return choices.mapNotNull { c ->
    val o = c as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
    val ref = (o["ref"] as? JsonPrimitive)?.content
    val name = (o["name"] as? JsonPrimitive)?.content
    if (ref.isNullOrBlank() || name.isNullOrBlank()) null else PlaceChoice(ref, name)
  }
}

/** Whether Medra asks about [item] now: a place waiting for a name, while `learning.places.ask` brings its questions. */
fun placeAsks(item: KnownItem): Boolean = item.kind == Known.PLACE && item.state == Known.WAITING && item.says("asking") == "true"

/** The items of a section that hold (or are learned or waiting), and those that stopped holding, for its "Historial". */
fun holdingAndHistory(items: List<KnownItem>): Pair<List<KnownItem>, List<KnownItem>> = items.partition { it.state != Known.INVALIDATED }

/**
 * Whether what the server read back after [action] is what the person will see: a correction or a restore holds (a
 * correction of a fact with their words), an invalidation or a forget no longer holds.
 */
fun readBackShows(action: String, kind: String, sent: String?, back: Acted): Boolean {
  val item = back.item
  return when (action) {
    Known.CORRECT -> item != null && item.state == Known.HOLDS && (kind !in setOf(Known.FACT, Known.PLACE) || sent == null || item.text == oneSpaced(sent))
    Known.NOT_PLACE -> item != null && item.state == Known.HOLDS && item.says("status") == "not_place"
    Known.RESTORE -> item != null && item.state == Known.HOLDS
    else -> item == null || item.state != Known.HOLDS
  }
}
