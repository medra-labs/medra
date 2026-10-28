package dev.medra.app.settings

import dev.medra.app.ui.home.PageKind

/**
 * The Medra page left of the home's first page (docs/DECISIONS.md, "The Medra page is minimal and horizontal, with a gear and
 * no dock"). The defaults are plain values, not code paths.
 */
data class MedraPageSettings(
  /** Whether the page is there; "Página de Medra" in the home's group of Ajustes changes it for the person. */
  val on: Boolean = true,
  /** Its rows, top to bottom. A kind left out is not shown. */
  val order: List<PageKind> = listOf(PageKind.Conversations, PageKind.Agents, PageKind.Routines, PageKind.Apps),
  /** How many of each kind its row shows before "Ver más". */
  val rows: Map<PageKind, Int> = mapOf(PageKind.Conversations to 6, PageKind.Agents to 8, PageKind.Routines to 6, PageKind.Apps to 8),
  /** Kinds whose row stays with nothing in it, outside a search, for what ends it (Conversations ends in "Nueva"). */
  val keepEmpty: List<PageKind> = listOf(PageKind.Conversations),
  /** How many of each kind a search on the page shows. */
  val searchRows: Int = 5,
  /** How many conversations and agents the drawer's search adds under the apps it found. */
  val drawerRows: Int = 3,
  /** The kinds the drawer's search finds besides apps. */
  val drawerKinds: List<PageKind> = listOf(PageKind.Conversations, PageKind.Agents),
  /** Let go after a slow swipe, the page opens once it is past this share of the screen, and closes short of it. */
  val settleShare: Float = 0.35f,
  /** A swipe at least this fast (dp per second) opens or closes the page whatever its share. */
  val flingDpPerSecond: Int = 400,
  /** Whether the dock fades away while the page is in sight, coming back on the home. */
  val hideDock: Boolean = true,
  /** How narrow a conversation or a routine may be in its row (dp). */
  val tileMinDp: Int = 120,
  /** How wide a conversation or a routine may be in its row (dp). */
  val tileMaxDp: Int = 170,
  /** How many lines a conversation's title may take in its row. */
  val titleLines: Int = 2,
  /** The size of an agent's face and of an app's icon in their rows (dp). */
  val faceDp: Int = 52,
)
