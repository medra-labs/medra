package dev.medra.app.ui.settings

import dev.medra.app.settings.ControlSettings
import org.junit.Assert.assertEquals
import org.junit.Test

/** One rule says how every choice is shown, checked over the whole table of counts, word lengths and lines under them. */
class ChoiceKindTest {
  private fun options(n: Int, label: String = "Short", hint: String? = null) = (1..n).map { SettingOption("k$it", label, hint) }

  @Test
  fun every_count_and_kind_of_option_gets_its_standard_control() {
    val look = ControlSettings()
    val table = listOf(
      options(1) to ChoiceKind.List,
      options(2) to ChoiceKind.Segmented,
      options(4) to ChoiceKind.Segmented,
      options(5) to ChoiceKind.List,
      options(7) to ChoiceKind.List,
      options(8) to ChoiceKind.Search,
      options(40) to ChoiceKind.Search,
      options(3, label = "A much longer option") to ChoiceKind.List,
      options(3, hint = "What it does") to ChoiceKind.List,
      options(9, hint = "What it does") to ChoiceKind.Search,
    )
    for ((opts, kind) in table) assertEquals("${opts.size} × ${opts.first()}", kind, choiceKindOf(opts, look))
  }

  @Test
  fun the_limits_are_settings() {
    val wide = ControlSettings(segmentedMax = 2, segmentedLabelChars = 30, listMax = 3)
    assertEquals(ChoiceKind.List, choiceKindOf(options(3), wide))
    assertEquals(ChoiceKind.Segmented, choiceKindOf(options(2, label = "A much longer option"), wide))
    assertEquals(ChoiceKind.Search, choiceKindOf(options(4), wide))
  }
}
