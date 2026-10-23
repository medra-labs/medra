package dev.medra.app.ui.render

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The icon a row or a carousel card leads with (docs/DECISIONS.md, "Arrows on rows and the group after a choice"): every
 * Lucide icon the contract takes but the send arrow, which an older screen may still carry and which is drawn as no icon.
 */
class LeadIconTest {
  private val icons = Regex("\"([a-z0-9-]+)\"").findAll(File("../../../packages/contract/src/lucide.ts").readText().substringAfter("LUCIDE_ICONS").substringBefore("];")).map { it.groupValues[1] }.toList()

  @Test
  fun everyIconLeadsButTheSendArrow() {
    assert(icons.size > 40 && "arrow-up" in icons && "trending-up" in icons) { icons }
    icons.forEach { assertEquals(it, if (it == "arrow-up") null else it, leadIcon(it)) }
    assertEquals(null, leadIcon(null))
  }
}
