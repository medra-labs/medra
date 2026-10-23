package dev.medra.app.ui.agents

import dev.medra.app.data.AwayEntry
import dev.medra.app.data.Trigger
import dev.medra.app.data.Wake
import org.junit.Assert.assertEquals
import org.junit.Test

/** "Already seen" in the wake log never repeats a wake the log lists, whatever kind of entry it is. */
class SeenBesidesLogTest {
  private fun wake(id: String) = Wake(id, "general", "morning", trigger = Trigger("schedule"), at = "2026-10-23T08:00:00+02:00", conversation = "c-$id", outcome = "done")

  private fun entry(source: String, key: String, status: String = "done") = AwayEntry("$source:$key:$status", source, status)

  @Test
  fun everySourceKeepsItsEntryUnlessItIsALoggedWake() {
    val wakes = listOf(wake("w1"), wake("w2"))
    val table = listOf(
      entry("routine", "w1") to false,
      entry("routine", "w2", "failed") to false,
      entry("routine", "w9") to true, // a wake the log no longer reaches (older than its window)
      entry("run", "w1") to true,
      entry("delegated", "w1") to true,
      entry("app", "w1") to true,
      entry("note", "w1") to true,
      entry("change", "w1") to true,
    )
    val kept = seenBesidesLog(table.map { it.first }, wakes).map { it.id }.toSet()
    for ((e, stays) in table) assertEquals(e.id, stays, e.id in kept)
  }

  @Test
  fun withNoLogEverythingSeenStays() {
    val earlier = listOf(entry("routine", "w1"), entry("app", "a"))
    assertEquals(earlier, seenBesidesLog(earlier, emptyList()))
  }
}
