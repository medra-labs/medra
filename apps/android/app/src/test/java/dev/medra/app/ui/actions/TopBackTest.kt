package dev.medra.app.ui.actions

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.settings.BarButton
import dev.medra.app.settings.BarSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** One rule for every screen's top back arrow (docs/DECISIONS.md, "One 'Ajustes' and one back"). */
class TopBackRuleTest {
  /** Every kind of bar a screen can be under, and whether that bar has Atrás of its own. */
  private val bars: List<Pair<BarSettings?, Boolean>> = listOf(
    null to false,
    BarSettings() to true,
    BarSettings(enabled = false) to false,
    BarSettings(buttons = listOf(BarButton.Home, BarButton.Settings)) to false,
    BarSettings(buttons = emptyList()) to false,
    BarSettings(buttons = listOf(BarButton.Back)) to true,
  )

  @Test
  fun `a screen under a bar with Atras draws no arrow, and every other screen keeps it`() {
    for (screen in TopBackScreen.entries) {
      for ((bar, barHasBack) in bars) {
        val expected = !(screen.underBar && barHasBack)
        assertEquals("$screen under $bar", expected, drawsTopBack(screen, bar))
      }
    }
  }

  @Test
  fun `every screen with a top arrow today is shown under the bar`() {
    // The default bar has Atrás, so by default none of them draws its own.
    assertTrue(TopBackScreen.entries.all { it.underBar })
    assertTrue(TopBackScreen.entries.none { drawsTopBack(it, BarSettings()) })
  }
}

@RunWith(AndroidJUnit4::class)
class TopBackUiTest {
  @get:Rule val rule = createComposeRule()

  @Test
  fun `the arrow is drawn and goes back only where the bar has no Atras`() {
    var back = 0
    var bar by androidx.compose.runtime.mutableStateOf<BarSettings?>(BarSettings(buttons = listOf(BarButton.Home)))
    rule.setContent {
      MaterialTheme { CompositionLocalProvider(LocalBottomBar provides bar) { TopBack(TopBackScreen.Models, { back++ }) } }
    }
    rule.onNodeWithContentDescription("Back").performClick()
    assertEquals(1, back)
    bar = BarSettings()
    rule.waitForIdle()
    rule.onNodeWithContentDescription("Back").assertDoesNotExist()
  }
}
