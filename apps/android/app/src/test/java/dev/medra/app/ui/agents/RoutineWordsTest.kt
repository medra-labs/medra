package dev.medra.app.ui.agents

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A routine's schedule and checks in words a person reads, not in cron or in the server's operator names. */
class RoutineWordsTest {
  @Test fun a_cron_of_one_time_on_whole_days_is_read_as_days_and_a_time() {
    val table = mapOf(
      "0 21 * * *" to CronWords("21:00", (1..7).toSet()),
      "30 6 * * 1-5" to CronWords("06:30", (1..5).toSet()),
      "5 10 * * 6,0" to CronWords("10:05", setOf(6, 7)),
      "0 8 * * 1,3-4,7" to CronWords("08:00", setOf(1, 3, 4, 7)),
    )
    table.forEach { (cron, words) -> assertEquals(cron, words, cronWords(cron)) }
  }

  @Test fun any_other_cron_stays_as_it_is() {
    listOf(null, "", "*/5 * * * *", "0 8,20 * * *", "0 8 1 * *", "0 8 * 6 *", "0 8 * * 5-1", "0 8 * * 9", "60 8 * * *", "0 8 * *")
      .forEach { assertNull(it.toString(), cronWords(it)) }
  }

  @Test fun every_check_operator_the_server_allows_has_a_symbol() {
    // The operators a check step may have, read from the server's own model so a new one fails here until it has a symbol.
    val steps = File("../../services/src/medra/steps.py").takeIf { it.exists() } ?: File("../../../services/src/medra/steps.py")
    val line = steps.readLines().first { it.trim().startsWith("op: Literal[") }
    val ops = Regex("\"([a-z]+)\"").findAll(line).map { it.groupValues[1] }.toList()
    assertTrue(ops.isNotEmpty())
    ops.forEach { op ->
      val symbol = checkSymbol(op)
      assertTrue("$op has no symbol", op in CHECK_SYMBOLS && symbol != op && symbol.none(Char::isLetter))
    }
  }
}
