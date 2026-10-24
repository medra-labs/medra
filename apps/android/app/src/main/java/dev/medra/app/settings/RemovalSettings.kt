package dev.medra.app.settings

/**
 * Every kind of thing the person can delete or take back on the phone, and every change made for them that can be undone.
 * Each goes through [dev.medra.app.ui.actions.removalPlan] and [dev.medra.app.ui.actions.Removals].
 */
enum class RemovalKind {
  Conversation,
  App,
  Agent,
  Routine,
  MemoryLine,
  Connection,
  /** The person paused an agent. */
  AgentPaused,
  /** A tool of an agent wrote a line into one of the person's notes. */
  NoteWritten,
  /** A file taken out of a conversation. */
  Attachment,
  /** An app taken back to an earlier version of its look; Undo takes it to the one it showed before. */
  AppRestored,
  /** A fact of "Lo que sé de ti", forgotten. */
  Fact,
  /** A whole note of the memory, deleted from its page (the server keeps a copy). */
  Note,
  /** Every fact of one kind (sleep, routines, apps, the day), forgotten. */
  FactKind,
  /** A line of a note in "Lo que sé de ti" that no longer holds: it leaves the note and stays in its history. */
  KnownLine,
  /** A preference the person gave, forgotten in "Lo que sé de ti": what was learned, or the default, counts again. */
  Preference,
  /** A change proposed for the person's notes, accepted in "Lo que sé de ti": it is written when the Undo is over. */
  ProposalAccepted,
  /** A change proposed for the person's notes, rejected: it is not proposed again. */
  ProposalRejected,
  /** A place of "Lo que sé de ti", forgotten: it leaves the list, and Medra does not ask about it or look it up again. */
  Place,
}

/**
 * How it is confirmed. [Undo]: it leaves the screen at once and is removed for good only when the Undo toast's time is over.
 * [Ask]: it asks first, in place, with words that say what goes. [Revert]: it is already done (a tool wrote it, a pause
 * took effect), and Undo puts it back as it was.
 */
enum class RemovalWay { Undo, Ask, Revert }

/**
 * How deleting and changing things is confirmed (docs/DECISIONS.md, "Undo instead of asking twice"). Most things go at
 * once with an Undo in a toast; the kinds in [asks] still ask first.
 */
data class RemovalSettings(
  /** How long Undo is offered. */
  val undoMillis: Long = 7000,
  /**
   * The kinds that ask first. A connection is removed with its sign-in and the tools it gave every agent, and a line of
   * memory is deleted from inside its own editor, where nothing could show it gone while Undo waits.
   */
  val asks: Set<RemovalKind> = setOf(RemovalKind.Connection, RemovalKind.MemoryLine),
  /** The kinds that are done when they happen, so Undo reverts them instead of holding them back. */
  val reverts: Set<RemovalKind> = setOf(RemovalKind.AgentPaused, RemovalKind.NoteWritten, RemovalKind.AppRestored),
)
