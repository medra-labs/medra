package dev.medra.app.ui.copy

/**
 * How many words each screen may show at rest, so text does not creep back (docs/DECISIONS.md, "Less text"). A screen's
 * budget counts every word it draws before anything is opened: titles, headings, rows and their one line. What waits
 * behind a tap (a note behind the info icon, a folded section, the full list behind "Ver todo") does not count.
 * `WordBudgetTest` draws each screen with full stand-in data, in Spanish and English, and fails past its budget.
 */
object WordBudgets {
  /** The most words any one line may have: a row's name, its value or its one line. */
  const val LINE = 9

  /** Ajustes at rest: its groups and their rows. */
  const val SETTINGS = 60

  /** Autonomía: a row per kind with who may change it. */
  const val AUTONOMY = 24

  /** "Lo que sé de ti" with every section folded: their names and counts. */
  const val KNOWN = 45

  /** A list that grows with use, capped, with its "Ver todo" (per list: names and one line each). */
  const val CAPPED_LIST = 40

  /** Agentes y apps with full stand-in lists: three capped lists and one offer at a time. */
  const val AGENTS = 110
}

/** The words of [texts]: runs of letters or digits between spaces, so "·" and "—" are not words. */
fun wordCount(texts: List<String>): Int = texts.sumOf { text -> text.split(Regex("\\s+")).count { w -> w.any(Char::isLetterOrDigit) } }
