package dev.medra.app.ui.home

import dev.medra.app.contract.Tone
import dev.medra.app.data.AwayEntry
import dev.medra.app.settings.AvatarState

/** Where a tap on an entry of the "Mientras no estabas" block goes. */
sealed interface AwayTarget {
  data class Conversation(val id: String, val agent: String) : AwayTarget
  data class App(val id: String) : AwayTarget
  data class Note(val name: String, val line: Int?) : AwayTarget
  /** "Lo que sé de ti", where the changes proposed to the person's notes are answered. */
  data object Known : AwayTarget
  /** The agent's routines, where a routine of steps shows its plan card and its runs, or waits for Activar. */
  data class Routine(val id: String, val agent: String) : AwayTarget
  data object Home : AwayTarget
}

/** What a tap on [entry] opens, for every kind the server sends (`opens.kind`): one rule, tested over the whole table. */
fun awayTarget(entry: AwayEntry): AwayTarget {
  val id = entry.opens.id?.takeIf { it.isNotBlank() }
  return when (entry.opens.kind) {
    "conversation" -> id?.let { AwayTarget.Conversation(it, entry.agent) } ?: AwayTarget.Home
    "app" -> id?.let { AwayTarget.App(it) } ?: AwayTarget.Home
    "note" -> id?.let { AwayTarget.Note(it, entry.opens.at) } ?: AwayTarget.Home
    "known" -> AwayTarget.Known
    "routine" -> id?.let { AwayTarget.Routine(it, entry.agent) } ?: AwayTarget.Home
    else -> AwayTarget.Home
  }
}

/** Where a routine's line goes: its agent's routines, with that routine brought into view. */
fun routinesKey(target: AwayTarget.Routine): dev.medra.app.Routines = dev.medra.app.Routines(target.agent, focus = target.id)

/** The agent's avatar is the state, with no badge: it waits for the person, it failed, it is still at it, or it is done. */
fun awayAvatar(entry: AwayEntry): AvatarState = when (entry.status) {
  "approval" -> AvatarState.Waiting
  "failed" -> AvatarState.Blocked
  "done" -> AvatarState.Done
  else -> if (entry.source == "routine") AvatarState.Working else AvatarState.Idle
}

/** The line takes an outcome colour only where it means one: what needs care, and what went wrong. */
fun awayTone(entry: AwayEntry): Tone? = when (entry.status) {
  "approval" -> Tone.Warn
  "failed" -> Tone.Danger
  else -> null
}

/**
 * What the block can do in place for an entry, besides opening it: answer a permission or a proposed change (yes or no),
 * undo a change an agent made by itself, or wake a failed routine again.
 */
enum class AwayAction { Answer, Undo, Retry, None }

fun awayAction(entry: AwayEntry): AwayAction = when {
  entry.needsYou && entry.ask?.inPlace == true -> AwayAction.Answer
  entry.change != null && "approve" in entry.change.actions -> AwayAction.Answer
  entry.change != null && "undo" in entry.change.actions -> AwayAction.Undo
  entry.status == "failed" && entry.retry != null -> AwayAction.Retry
  else -> AwayAction.None
}

/** The server's action for a yes or a no to an entry: a proposed change is approved or declined; anything else is a permission. */
fun changeAnswer(allow: Boolean): String = if (allow) "approve" else "decline"

/**
 * The entries the person has seen once they leave the home with them on screen: everything shown, except what still waits
 * for their answer, which stays until it is answered.
 */
fun seenOnLeave(shown: List<AwayEntry>): List<String> = shown.filterNot { it.needsYou }.map { it.id }

/** What opening an entry tells the server it saw: the entry, and its conversation when it opens one (what happened there is seen). */
fun seenOnOpen(entry: AwayEntry): Pair<List<String>, String?> {
  val target = awayTarget(entry)
  return (if (entry.needsYou) emptyList() else listOf(entry.id)) to (target as? AwayTarget.Conversation)?.id
}
