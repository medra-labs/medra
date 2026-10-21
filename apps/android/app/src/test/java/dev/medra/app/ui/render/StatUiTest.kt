package dev.medra.app.ui.render

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.contract.Better
import dev.medra.app.contract.Emphasis
import dev.medra.app.contract.Layout
import dev.medra.app.contract.Piece
import dev.medra.app.contract.PieceSize
import dev.medra.app.contract.StatVariant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A stat draws each look it can take, falls back from one it cannot, and stats together take one look. The stories' stats. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StatUiTest {
  @get:Rule val rule = createComposeRule()

  private val sleep = Piece.Stat(label = "Sueño, media semanal", value = "6.9 h", delta = "−0.4 h", vs = "frente a la semana pasada", goal = 8.0, better = Better.More)
  private val spending = Piece.Stat(label = "Gasto de octubre", value = "1.240 €", delta = "+90 €", vs = "frente a septiembre", goal = 1100.0, better = Better.Less)
  private val steps = Piece.Stat(label = "Pasos al día", value = "9.100 pasos", delta = "+1.300", vs = "frente al lunes", values = listOf(7800.0, 7400.0, 5800.0, 8100.0, 8900.0, 7600.0, 9100.0), better = Better.More, variant = StatVariant.Trend)
  private val weight = Piece.Stat(label = "Peso", value = "71,5 kg", delta = "−0,9 kg", vs = "en 7 días", values = listOf(72.4, 72.3, 72.1, 71.9, 71.8, 71.6, 71.5), better = Better.Less, variant = StatVariant.Trend)
  private val reading = Piece.Stat(label = "Plan de lectura", value = "73 %", note = "11 de 15 capítulos", goal = 80.0, variant = StatVariant.Ring)

  private fun show(piece: Piece) = rule.setContent { MaterialTheme { PieceView(piece) } }

  @Test
  fun anOldStatShowsItsLabelValueChangeAndNote() {
    show(Piece.Stat(label = "Huevo", value = "70 kcal", note = "uno grande", delta = "+5"))
    listOf("Huevo", "70 kcal", "uno grande", "+5").forEach { rule.onNodeWithText(it).assertExists() }
  }

  @Test
  fun aGoalIsABulletBarWithTheGoalWrittenUnderIt() {
    show(sleep)
    rule.onNodeWithText("6.9 h").assertExists()
    rule.onNodeWithText("frente a la semana pasada", substring = true).assertExists()
    rule.onNodeWithText("goal 8 h").assertExists()
    rule.onNodeWithText("worse").assertDoesNotExist() // No worse-to-better legend.
  }

  @Test
  fun aGoalFollowsHowTheValueIsWritten() {
    show(spending)
    rule.onNodeWithText("goal 1.100 €").assertExists()
  }

  @Test
  fun aRingIsForAShareAndAskedForHoursItIsABar() {
    show(reading)
    rule.onNodeWithText("73 %").assertExists()
    rule.onNodeWithText("goal 80 %").assertExists()
    rule.onNodeWithText("11 de 15 capítulos").assertExists()
  }

  @Test
  fun aRingOnHoursFallsBackToTheBar() {
    show(sleep.copy(variant = StatVariant.Ring))
    rule.onNodeWithText("goal 8 h").assertExists()
  }

  @Test
  fun aSparklineFromZeroSaysWhatItShows() {
    show(steps)
    rule.onNodeWithContentDescription("Pasos al día: rising, from 7.800 pasos to 9.100 pasos, lowest 5.800 pasos, highest 9.100 pasos").assertExists()
    rule.onAllNodesWithText("axis starts at", substring = true).assertCountEquals(0)
  }

  @Test
  fun aSparklineThatWouldBarelyMoveSaysWhereItsAxisStarts() {
    show(weight)
    rule.onNodeWithText("axis starts at 71,5 kg").assertExists()
    rule.onNodeWithContentDescription("axis starts at 71,5 kg", substring = true).assertExists()
  }

  @Test
  fun everyEmphasisAndSizeDraws() {
    show(Piece.Group(children = listOf(Emphasis.Ghost, Emphasis.Soft, Emphasis.Solid).flatMap { e -> PieceSize.entries.map { s -> sleep.copy(label = "$e $s", emphasis = e, size = s) } }))
    rule.onAllNodesWithText("goal 8 h").assertCountEquals(9)
  }

  @Test
  fun barsBesideABareFigureAreAllPlain() {
    show(Piece.Group(layout = Layout.Row, children = listOf(sleep, Piece.Stat(label = "Siestas", value = "2", delta = "+1", vs = "frente a la semana pasada"))))
    rule.onNodeWithText("goal 8 h").assertDoesNotExist()
    rule.onNodeWithText("Siestas").assertExists()
  }

  @Test
  fun barsSideBySideSitLevel() {
    show(Piece.Group(layout = Layout.Row, children = listOf(sleep, spending)))
    val a = rule.onNodeWithText("goal 8 h").getUnclippedBoundsInRoot()
    val b = rule.onNodeWithText("goal 1.100 €").getUnclippedBoundsInRoot()
    assertEquals(a.top, b.top)
  }

  @Test
  fun sparklinesInOneUnitShareAScale() {
    val mine = Piece.Stat(label = "Tus pasos", value = "9.100 pasos", values = listOf(7800.0, 7400.0, 5800.0, 8100.0, 8900.0, 7600.0, 9100.0), better = Better.More, variant = StatVariant.Trend)
    val hers = Piece.Stat(label = "Pasos de Lucía", value = "4.200 pasos", values = listOf(5200.0, 4800.0, 5100.0, 3900.0, 4400.0, 4600.0, 4200.0), better = Better.More, variant = StatVariant.Trend)
    show(Piece.Group(layout = Layout.Row, children = listOf(mine, hers)))
    // On its own Lucía's week would start at its lowest; beside a larger one in the same unit it starts at zero.
    rule.onAllNodesWithText("axis starts at", substring = true).assertCountEquals(0)
  }
}

/** The words around a figure are in the app's language. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StatSpanishUiTest {
  @get:Rule val rule = createComposeRule()

  @Test
  fun aBarSaysMeta() {
    rule.setContent { MaterialTheme { PieceView(Piece.Stat(label = "Sueño", value = "6.9 h", goal = 8.0)) } }
    rule.onNodeWithText("meta 8 h").assertExists()
  }

  @Test
  fun aTrendSaysWhereItsAxisStarts() {
    rule.setContent { MaterialTheme { PieceView(Piece.Stat(label = "Peso", value = "71,5 kg", values = listOf(72.4, 72.1, 71.8, 71.5), better = Better.Less, variant = StatVariant.Trend)) } }
    rule.onNodeWithText("el eje empieza en 71,5 kg").assertExists()
    rule.onNodeWithContentDescription("Peso: bajando, de 72,4 kg a 71,5 kg", substring = true).assertExists()
  }
}
