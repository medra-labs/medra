package dev.medra.app.ui.actions

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.medra.app.settings.ActionSettings

/** Where an action button is: itself, working, or showing what happened for a moment. */
enum class ActionPhase { Rest, Working, Done, Failed }

/**
 * What an action button calls itself in each phase. The word beside the icon is the label, or what came of it; the name
 * (what a screen reader and a hint say) is what it is doing while it works.
 */
data class ActionLabels(val label: String, val working: String, val done: String, val error: String) {
  fun word(phase: ActionPhase): String = when (phase) {
    ActionPhase.Done -> done
    ActionPhase.Failed -> error
    else -> label
  }

  fun name(phase: ActionPhase): String = if (phase == ActionPhase.Working) working else word(phase)
}

/** Only a button at rest takes a press: a second one mid-work would start the action again. */
fun ActionPhase.pressable(): Boolean = this == ActionPhase.Rest

/**
 * A retry whose work is somebody else's (the conversation sending a message again): the button is working from the press
 * until the work it started has run and stopped. [started] says the work has been seen running, so the moment before it
 * starts, when it is still stopped, is not taken for its end.
 */
data class RetryTrack(val phase: ActionPhase = ActionPhase.Rest, val started: Boolean = false) {
  fun press(): RetryTrack = if (phase == ActionPhase.Rest) RetryTrack(ActionPhase.Working) else this

  /** What the work is doing now, and whether it ended in a failure that is still on screen. */
  fun observe(working: Boolean, failed: Boolean): RetryTrack = when {
    phase != ActionPhase.Working -> this
    working -> copy(started = true)
    started -> RetryTrack(if (failed) ActionPhase.Failed else ActionPhase.Done)
    else -> this
  }

  /** The outcome has been read: back to rest. */
  fun read(): RetryTrack = if (phase == ActionPhase.Done || phase == ActionPhase.Failed) RetryTrack() else this
}

/** Where a confirm button is. Leaving is the question fading before the pill folds back or the action starts. */
enum class ConfirmState { Rest, Asking, Leaving, Working, Done, Failed }

/** The trigger, pressed: it asks from rest, and takes the question back while it asks. */
fun ConfirmState.afterPress(): ConfirmState = when (this) {
  ConfirmState.Rest -> ConfirmState.Asking
  ConfirmState.Asking -> ConfirmState.Leaving
  else -> this
}

/** Cancelling, Escape or a touch elsewhere: only a question that is asked can be taken back. */
fun ConfirmState.afterCancel(): ConfirmState = if (this == ConfirmState.Asking) ConfirmState.Leaving else this

/** Confirming: only a question that is asked can be answered. */
fun ConfirmState.afterConfirm(): ConfirmState = if (this == ConfirmState.Asking) ConfirmState.Leaving else this

/** The question has faded: the action starts when it was confirmed, and the square is itself again when it was not. */
fun ConfirmState.afterLeaving(confirmed: Boolean): ConfirmState =
  if (this == ConfirmState.Leaving) (if (confirmed) ConfirmState.Working else ConfirmState.Rest) else this

/** The action ended. */
fun ConfirmState.afterWork(succeeded: Boolean): ConfirmState =
  if (this == ConfirmState.Working) (if (succeeded) ConfirmState.Done else ConfirmState.Failed) else this

/** The square shows its icon until the action starts. */
fun ConfirmState.showsIcon(): Boolean = this == ConfirmState.Rest || this == ConfirmState.Asking || this == ConfirmState.Leaving

/** While it works and once it has ended, the square takes the tint of its tone. */
fun ConfirmState.tinted(): Boolean = this == ConfirmState.Working || this == ConfirmState.Done || this == ConfirmState.Failed

/** A pill that is leaving, working or showing an outcome takes no press. */
fun ConfirmState.busy(): Boolean = this == ConfirmState.Leaving || tinted()

/** The square, or the square with the question's half beside it: a gap, two answers and their room. */
fun confirmWidth(asking: Boolean, size: Dp, answer: Dp): Dp = if (asking) size + 8.dp + 16.dp + answer * 2 + 6.dp else size

/** The corner of the pill, in the same share of its height as the reference's 14 of 40. */
fun confirmCorner(size: Dp): Dp = size * 0.35f

/**
 * Whether a call the person is asked about must be confirmed again in its own square: the effects the settings name
 * (reaching out of the phone) and a write that cannot be undone. A call that does not say what it does asks once.
 */
fun asksAgain(effect: String?, undoable: Boolean?, settings: ActionSettings): Boolean =
  effect != null && (effect in settings.askAgainEffects || (settings.askAgainWhenNotUndoable && effect == "write" && undoable == false))

/**
 * Where a hint sits: centred above what it names with [gap] between, kept [margin] from the edges of the window, and below
 * it when there is no room above.
 */
fun hintOffset(anchor: IntRect, popup: IntSize, window: IntSize, gap: Int, margin: Int): IntOffset {
  val x = (anchor.center.x - popup.width / 2).coerceIn(margin, maxOf(margin, window.width - margin - popup.width))
  val above = anchor.top - gap - popup.height
  val y = if (above >= margin) above else anchor.bottom + gap
  return IntOffset(x, y)
}

/** A count as a badge shows it: past [max], `max+`. */
fun countText(value: Int, max: Int = 99): String = if (value > max) "$max+" else value.coerceAtLeast(0).toString()

/** Where a switch's knob rests, from the start of its track: at the inset when off, at the far end less the inset when on. */
fun switchKnobX(on: Boolean, track: Dp, knob: Dp, inset: Dp): Dp = if (on) track - knob - inset else inset
