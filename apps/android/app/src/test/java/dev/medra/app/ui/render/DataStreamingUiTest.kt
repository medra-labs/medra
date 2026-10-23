package dev.medra.app.ui.render

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.contract.Lane
import dev.medra.app.contract.MeterItem
import dev.medra.app.contract.MeterRow
import dev.medra.app.contract.MetricVariant
import dev.medra.app.contract.Piece
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Data pieces as they look half-written while an answer streams in: a top of 0 or missing, no history yet, a time cut
 * short, a fraction that is not a number. Each one draws and grows without crashing (an animation to NaN throws).
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class DataStreamingUiTest {
  @get:Rule val rule = createComposeRule()

  private fun grows(piece: Piece, label: String) {
    rule.setContent { MaterialTheme { Column { PieceView(piece) } } }
    rule.mainClock.advanceTimeBy(5_000)
    rule.waitForIdle()
    rule.onNodeWithText(label).assertExists()
  }

  @Test fun barsThatAreAllZero() = grows(Piece.Bars(label = "Agua", values = listOf(0.0, 0.0, 0.0), goal = 2.0), "Agua")

  @Test fun barsWithATopOfZero() = grows(Piece.Bars(label = "Agua", values = listOf(0.0, 1.0), max = 0.0, goal = 2.0), "Agua")

  @Test fun barsWithNoValuesYet() = grows(Piece.Bars(label = "Agua", values = emptyList()), "Agua")

  @Test fun aMetricWithNoHistoryYet() = grows(Piece.Metric(label = "Pasos", value = "0", values = emptyList()), "Pasos")

  @Test fun aLineMetricWithNoHistoryYet() = grows(Piece.Metric(label = "Pasos", value = "0", values = emptyList(), variant = MetricVariant.Line), "Pasos")

  @Test fun aMetricThatIsAllZero() = grows(Piece.Metric(label = "Pasos", value = "0", values = listOf(0.0, 0.0), goal = 0.0), "Pasos")

  @Test fun aMeterWithATopOfZero() = grows(Piece.Meter(rows = listOf(MeterRow("Medidor", 0.0, listOf(MeterItem("a", 0.0, "0"), MeterItem("b", 3.0, "3"))))), "Medidor")

  @Test fun aRingThatIsNotANumber() = grows(Piece.Ring(value = Double.NaN, label = "Anillo"), "Anillo")

  @Test fun aProgressThatIsNotANumber() = grows(Piece.Progress(label = "Progreso", value = Double.NaN), "Progreso")

  @Test fun aTimelineWithAnEmptySpanAndATimeCutShort() = grows(Piece.Timeline(from = "07:00", to = "07:00", lanes = listOf(Lane("Carril", "07:00", "07:"))), "Carril")

  @Test fun aLineWithNoValuesYet() = grows(Piece.Line(label = "Línea", values = emptyList()), "Línea")
}
