package dev.medra.app.ui.selection

import dev.medra.app.settings.MoreAction

/** A letter or a digit in any script: what a word is made of. */
private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '\'' || c == '’' || c == '-'

/**
 * The word at [offset] in [text], or null when there is none (a space, a mark, past the end). A word is a run of letters
 * and digits in any script, with the apostrophes and hyphens inside it ("l'aigua", "co-op"), never at its ends.
 */
fun wordAt(text: String, offset: Int): IntRange? {
  if (text.isEmpty()) return null
  // A tap just past a word's last letter still means that word.
  val at = when {
    offset in text.indices && text[offset].isLetterOrDigit() -> offset
    offset - 1 in text.indices && text[offset - 1].isLetterOrDigit() -> offset - 1
    else -> return null
  }
  var start = at
  var end = at
  while (start > 0 && isWordChar(text[start - 1])) start--
  while (end < text.lastIndex && isWordChar(text[end + 1])) end++
  while (start <= end && !text[start].isLetterOrDigit()) start++
  while (end >= start && !text[end].isLetterOrDigit()) end--
  return if (start <= end) start..end else null
}

/**
 * Where a glance at a selection is anchored: the selection's own text. The bounds the system gives for its menu reach down
 * past the last line to the bottom of the handles hanging under it ([handlePx] tall), which put the glance one line too
 * low; a tapped word has no handles and is measured at the word, so the two now land alike. Bounds no taller than the
 * handles are kept as they are.
 */
fun selectionAnchor(bounds: androidx.compose.ui.geometry.Rect, handlePx: Float): androidx.compose.ui.geometry.Rect =
  if (handlePx > 0f && bounds.height > handlePx) bounds.copy(bottom = bounds.bottom - handlePx) else bounds

/** What the selection bar holds, left to right: the system's Copy and Select all, Medra's Explain and Ask, and More. All weigh the same. */
enum class BarAction { Copy, SelectAll, Explain, Ask, More }

/**
 * The bar for a selection: Copy and Select all when the system offers them (a field that is not editable has no Cut or
 * Paste, and those go to More), Explain and Ask when Medra can, and More when it has anything to hold.
 */
fun barActions(canCopy: Boolean, canSelectAll: Boolean, canExplain: Boolean, moreCount: Int): List<BarAction> = buildList {
  if (canCopy) add(BarAction.Copy)
  if (canSelectAll) add(BarAction.SelectAll)
  if (canExplain && canCopy) { add(BarAction.Explain); add(BarAction.Ask) }
  if (moreCount > 0) add(BarAction.More)
}

/** One line of More: one of Medra's own actions, in the order the settings give, or one of the system's that is not in the bar. */
sealed interface MoreItem {
  data class Medra(val action: MoreAction) : MoreItem
  data class System(val label: String, val run: () -> Unit) : MoreItem
}

/** More: Medra's actions in the settings' order (each once), then the system's own that the bar does not show. */
fun moreItems(settings: List<MoreAction>, system: List<MoreItem.System>): List<MoreItem> = settings.distinct().map { MoreItem.Medra(it) } + system

/** The icon of each of Medra's More actions, from Medra's Lucide set. */
fun moreIcon(action: MoreAction): String = when (action) {
  MoreAction.Share -> "share-2"
  MoreAction.Search -> "search"
  MoreAction.Listen -> "volume-2"
  MoreAction.Remind -> "bell"
  MoreAction.Save -> "bookmark"
}
