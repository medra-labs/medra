package dev.medra.app.ui.fields

/** The bar makes room and the send button pulls out while the person is writing, has written, or an answer is on its way. */
internal fun barActive(focused: Boolean, ready: Boolean, responding: Boolean): Boolean = focused || ready || responding

/** Send does something when there are words to send, or turns into stop while the answer is written. */
internal fun sendEnabled(ready: Boolean, responding: Boolean): Boolean = ready || responding

/** How much room the bar leaves for the button at [pull] (0 tucked in, 1 out): the button and the gap, in pixels. */
internal fun dropInset(pull: Float, button: Float, gap: Float): Float = pull * (button + gap)

/** Where the button rests along the bar: [tuck] inside its end when tucked in, in place when out. Negative is toward the bar. */
internal fun dropShift(pull: Float, tuck: Float): Float = -(1f - pull) * tuck

/** Enter sends; Shift+Enter starts a new line. */
internal fun sendsOnEnter(shift: Boolean): Boolean = !shift

/** What was heard goes after what is written, with one space between, and never replaces it. */
internal fun withDictation(text: String, heard: String?): String {
  val words = heard?.trim().orEmpty()
  if (words.isEmpty()) return text
  return if (text.isBlank()) words else text.trimEnd() + " " + words
}

/** A search folds back when focus leaves it only if there is nothing to keep: a query stays on show. */
internal fun searchFoldsOnBlur(query: String): Boolean = query.isEmpty()

/** Escape clears the query first and only then lets go of the field. */
internal enum class EscapeStep { Clear, Release }

internal fun searchEscape(query: String): EscapeStep = if (query.isNotEmpty()) EscapeStep.Clear else EscapeStep.Release

/** Whether the send/stop button takes touches: only out of the bar and able to act. Otherwise it lies over the mic and must let them through. */
internal fun buttonTakesTouch(active: Boolean, ready: Boolean, working: Boolean): Boolean = active && sendEnabled(ready, working)
