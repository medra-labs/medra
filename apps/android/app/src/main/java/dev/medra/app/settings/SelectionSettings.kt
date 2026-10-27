package dev.medra.app.settings

/**
 * What More holds in the selection menu, each a thing done with the selected text. Share and Search hand it to the phone,
 * Listen reads it aloud, Remind and Save ask Medra in a new conversation, as the person would.
 */
enum class MoreAction { Share, Search, Listen, Remind, Save }

/**
 * Selecting text in Medra (docs/DECISIONS.md, "Selecting text keeps the system's menu and adds Curio's two actions"): the
 * system's Copy, Select all and More, with Explain and Ask Medra beside them, all of equal weight; a tap on a word gives the
 * same glance as Explain.
 */
data class SelectionSettings(
  /** The actions More holds, in order, before the system's own items that are not in the bar (Cut, Paste, other apps' actions). */
  val more: List<MoreAction> = listOf(MoreAction.Share, MoreAction.Search, MoreAction.Listen, MoreAction.Remind, MoreAction.Save),
  /** Whether a tap on a single word opens its glance without selecting it. */
  val tapWord: Boolean = true,
  /** A press longer than this is the system's selection, not a tap on a word. */
  val tapMaxMillis: Int = 400,
  /** How long the bar waits for the selected text when Explain or Ask is pressed before giving up. */
  val readSelectionMillis: Int = 600,
  /** The glance: its margin from the screen's edges and from the text, in dp, and the most of the screen's height it takes. */
  val glanceMarginDp: Int = 14,
  val glanceGapDp: Int = 12,
  val glanceMaxHeightShare: Float = 0.6f,
  /** The most characters of the selection the glance shows as its title. */
  val glanceTitleChars: Int = 60,
  /** The most characters of the text around a selection a glance expanded into a conversation carries with it (the server reads 1200). */
  val contextChars: Int = 1200,
  /**
   * The selection handles hang under a selection's last line, and the system counts them in the selection's bounds; the
   * glance is anchored at the text itself, so their height (Compose's handle, 25 dp) is taken off the bottom.
   */
  val handleDp: Int = 25,
  /** How a glance opens and closes, on Medra's one curve. */
  val openMillis: Int = 400,
  val closeMillis: Int = 250,
)
