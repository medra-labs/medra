package dev.medra.app.data

import dev.medra.app.contract.Piece

/**
 * A screen read again while it is still being written, kept steady: a piece that was on screen never goes away until the
 * text is whole. A statement half written can read as invalid for a chunk (a variant cut at `"pos` before `"poster"`), and
 * the reader then leaves its piece out; here the piece it had a moment ago stays in its place instead, so nothing blinks.
 * Most pieces have no id, so they are lined up by their place and kind.
 * Once the text is whole ([final]) the screen is exactly what was written. Only a text that grew from the one [previous]
 * was read from is held to it: after a retry what was shown is held instead (data/Held.kt).
 */
fun steadyScreen(previous: OpenUiScreen?, next: OpenUiScreen, final: Boolean): OpenUiScreen {
  if (final || previous == null) return next
  if (previous.piece !is Piece.Group || next.piece !is Piece.Group) return next
  // The same lining up as a held screen after a retry (data/Held.kt), so the two never drift.
  return steadyPieces(previous, next).first
}

/**
 * How far a page's screen is: the pieces its root names ([total]), as soon as the root is written, and how many of them
 * are on screen ([shown]). Null until the root says how many there will be. It is what the status line counts while the
 * page is written, so it moves on with each piece.
 */
data class StreamProgress(val shown: Int, val total: Int)

private val rootList = Regex("""(?m)^\s*root\s*=\s*[A-Za-z_][\w.]*\s*\(\s*\[([^\]]*)]""")

fun streamProgress(code: String?, screen: OpenUiScreen): StreamProgress? {
  val names = rootList.find(code ?: return null)?.groupValues?.get(1)?.split(',')?.map { it.trim() }?.filter { it.matches(Regex("""[A-Za-z_]\w*""")) }.orEmpty()
  if (names.isEmpty()) return null
  val shown = when (val p = screen.piece) {
    is Piece.Group -> p.children.size
    null -> 0
    else -> 1
  }
  return StreamProgress(minOf(shown, names.size), names.size)
}
