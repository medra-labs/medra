package dev.medra.app.data

import dev.medra.app.contract.Layout
import dev.medra.app.contract.Piece
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Why the server dropped the text so far and writes another (services/src/medra/harness/loop.py, the `retry` event):
 * a tool call came after it, the reader found faults it corrects, the model's stream broke, or the person wrote while it
 * was written. [Unknown] is a retry from an older log, which said no cause.
 */
enum class RetryCause {
  Tool,
  Faults,
  Provider,
  Steer,
  Unknown;

  companion object {
    fun of(text: String): RetryCause {
      val cause = runCatching { Json.parseToJsonElement(text).jsonObject["cause"]?.jsonPrimitive?.content }.getOrNull()
      return entries.firstOrNull { it.name.equals(cause, ignoreCase = true) } ?: Unknown
    }
  }
}

/**
 * What an answer showed when the server began it again: its words before the screen, the screen's pieces, its words
 * after. It stays on screen, quietly marked as being fixed, until the new text has pieces of its own to put in its place.
 * The screen is kept as the pieces it had then, without its live session, which the new text takes over.
 */
data class Held(val before: String = "", val screen: OpenUiScreen = OpenUiScreen(null, emptyList()), val after: String = "") {
  val isEmpty: Boolean get() = before.isEmpty() && screen.piece == null && after.isEmpty()
}

/**
 * The one rule every retry goes through: what the person sees is never wiped. [shown] is what is on screen now (which may
 * already mix pieces of an earlier hold with new ones); when nothing is shown, the earlier hold [earlier] stays. The cause
 * is listed so a new kind of retry has to be decided here (RetryHoldTest runs the whole table).
 */
fun holdOnRetry(cause: RetryCause, shown: Held, earlier: Held?): Held? = when (cause) {
  RetryCause.Tool, RetryCause.Faults, RetryCause.Provider, RetryCause.Steer, RetryCause.Unknown ->
    if (shown.isEmpty) earlier else shown.copy(screen = OpenUiScreen(shown.screen.piece, shown.screen.errors))
}

/** Which of what shows is still held from before a retry, and so shown as being fixed: the words before, pieces by index, the words after. */
data class Stale(val before: Boolean = false, val pieces: Set<Int> = emptySet(), val after: Boolean = false) {
  val any: Boolean get() = before || pieces.isNotEmpty() || after
}

/** What shows while a hold lasts: the new text's words and pieces where they have come, the held ones elsewhere. */
data class WhileHeld(val before: String, val screen: OpenUiScreen, val after: String, val stale: Stale)

/**
 * The new text of an answer over what [held] kept. Words before the screen change once the new ones are as long or the
 * screen has started (so they are whole); the screen changes piece by piece, each new piece taking the place of the held
 * one of its kind, as [steadyScreen] does while a text grows; the words after change once new ones come.
 */
fun whileHeld(held: Held, before: String, screen: OpenUiScreen, after: String, screenStarted: Boolean): WhileHeld {
  val newBefore = screenStarted || before.length >= held.before.length
  val (pieces, heldPieces) = steadyPieces(held.screen, screen)
  return WhileHeld(
    before = if (newBefore) before else held.before,
    screen = pieces,
    after = after.ifEmpty { held.after },
    stale = Stale(before = !newBefore && held.before.isNotEmpty(), pieces = heldPieces, after = after.isEmpty() && held.after.isNotEmpty()),
  )
}

/**
 * [next] over [previous], with each piece of [previous] that [next] has nothing of its kind for at its place kept, and the
 * indices of the kept ones. A screen that is not a column of pieces is taken whole once it has a piece.
 */
internal fun steadyPieces(previous: OpenUiScreen, next: OpenUiScreen): Pair<OpenUiScreen, Set<Int>> {
  val before = previous.piece
  val now = next.piece
  if (before == null) return next to emptySet()
  val beforeGroup = before as? Piece.Group
  val nowGroup = now as? Piece.Group
  if (beforeGroup == null || beforeGroup.layout == Layout.Row || (nowGroup != null && nowGroup.layout == Layout.Row)) {
    return if (now != null) next to emptySet() else previous to setOf(0)
  }
  val children = nowGroup?.children.orEmpty()
  // Pieces arrive in the order the root names them, so the two lists line up in order.
  val kept = ArrayList<Piece>()
  val held = HashSet<Int>()
  var j = 0
  for (piece in beforeGroup.children) {
    val match = children.getOrNull(j)
    if (match != null && match::class == piece::class) {
      kept += match
      j++
    } else {
      held += kept.size
      kept += piece
    }
  }
  kept += children.drop(j)
  if (held.isEmpty() && nowGroup != null) return next to emptySet()
  return OpenUiScreen((nowGroup ?: beforeGroup).copy(children = kept), next.errors) to held
}
