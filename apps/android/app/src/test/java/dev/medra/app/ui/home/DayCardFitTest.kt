package dev.medra.app.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.contract.Piece
import dev.medra.app.data.DayCard
import dev.medra.app.data.MorningState
import dev.medra.app.data.OpenUiScreen
import dev.medra.app.settings.DayCardSettings
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The day card in its block: never cut, whatever the block's size; the rest a tap away, and its settings never inside it. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class DayCardFitTest {
  @get:Rule val rule = createComposeRule()

  private val card = Piece.Group(
    children = listOf(
      Piece.Hero(icon = "cloud-rain", title = "Chubascos esta noche", text = "15,3 °C ahora · entre 9,9 y 16,4 °C. Llévate paraguas."),
      Piece.Text(text = "Agua: 0 de 2 L"),
      Piece.Text(text = "Meditar: 0 de 1"),
    ),
  )

  private fun show(height: Dp, morning: MorningState? = null) {
    rule.mainClock.autoAdvance = false
    rule.setContent {
      MaterialTheme {
        Box(Modifier.size(320.dp, height)) {
          DayCardSection(
            DayCardState(DayCardPhase.Shown, DayCard(date = "2026-10-22", screen = "", createdAt = "2026-10-22T07:30:00+02:00"), OpenUiScreen(card, emptyList())),
            DayCardSettings(),
            onRefresh = {}, onAsk = {}, onSay = {}, onPress = {}, onArrived = {},
            modifier = Modifier.fillMaxSize(),
            morning = morning,
          )
        }
      }
    }
    rule.mainClock.advanceTimeBy(2_000)
  }

  @Test
  fun `a one-row block shows the card's face whole, and the face opens the whole card`() {
    show(88.dp)
    rule.onNodeWithText("Chubascos esta noche").assertExists()
    rule.onNodeWithText("Agua: 0 de 2 L").assertDoesNotExist()
    rule.onNodeWithText("Chubascos esta noche").performClick()
    rule.mainClock.advanceTimeBy(2_000)
    rule.onNodeWithText("Day card").assertExists()
    rule.onAllNodesWithText("Agua: 0 de 2 L").assertCountEquals(1)
  }

  @Test
  fun `a taller block shows the pieces that fit whole and says how many more`() {
    show(125.dp)
    rule.onNodeWithText("Chubascos esta noche").assertExists()
    rule.onNodeWithText("Agua: 0 de 2 L").assertDoesNotExist()
    rule.onNodeWithText("more", substring = true).assertExists()
  }

  @Test
  fun `the morning settings open in a sheet, not inside the card`() {
    show(88.dp, MorningState(on = true, at = "07:30", notify = true, enabled = true))
    rule.onNodeWithContentDescription("Morning summary settings").performClick()
    rule.mainClock.advanceTimeBy(2_000)
    rule.onNodeWithText("07:30").assertExists()
    // The switch's name shows once, beside it.
    rule.onAllNodesWithText("Every morning").assertCountEquals(1)
  }
}
