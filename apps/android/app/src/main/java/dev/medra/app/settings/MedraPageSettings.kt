package dev.medra.app.settings

import dev.medra.app.ui.home.PageKind

/**
 * The Medra page left of the home's first page (docs/DECISIONS.md, "Conversations, agents and the rest of Medra live on a
 * page left of the home"). The defaults are plain values, not code paths.
 */
data class MedraPageSettings(
  /** Whether the page is there; "Página de Medra" in the home's group of Ajustes changes it for the person. */
  val on: Boolean = true,
  /** Its sections, top to bottom. A kind left out is not shown. */
  val order: List<PageKind> = listOf(PageKind.Conversations, PageKind.Agents, PageKind.Routines, PageKind.Apps),
  /** How many of each kind the page shows before "Ver más". */
  val rows: Map<PageKind, Int> = mapOf(PageKind.Conversations to 4, PageKind.Agents to 3, PageKind.Routines to 3, PageKind.Apps to 3),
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
)
