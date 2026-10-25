package dev.medra.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class PickerEmptyTextTest {
  @Test fun `an empty list with nothing searched says there is nothing to choose, not that nothing matches «»`() {
    assertEquals("none", pickerEmptyText("", "none", "nothing matches"))
    assertEquals("none", pickerEmptyText("   ", "none", "nothing matches"))
  }

  @Test fun `a search with no result says nothing matches it`() =
    assertEquals("nothing matches", pickerEmptyText("casa", "none", "nothing matches"))
}
