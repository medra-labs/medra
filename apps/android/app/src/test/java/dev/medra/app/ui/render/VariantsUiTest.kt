package dev.medra.app.ui.render

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.contract.CalloutVariant
import dev.medra.app.contract.CarouselItem
import dev.medra.app.contract.CarouselVariant
import dev.medra.app.contract.Emphasis
import dev.medra.app.contract.MetricVariant
import dev.medra.app.contract.Piece
import dev.medra.app.contract.PieceSize
import dev.medra.app.contract.RowLead
import dev.medra.app.contract.Tone
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Row, Callout, Metric and Carousel draw every variant the contract offers them, and a call from before still draws. The stories' content. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VariantsUiTest {
  @get:Rule val rule = createComposeRule()

  private fun show(vararg pieces: Piece) = rule.setContent { MaterialTheme { PageView(pieces.toList(), go = {}) } }

  private val films = listOf(
    Piece.Row(title = "Ex Machina", text = "Tensa, en una casa", meta = "1h 48", photo = "film0", icon = "clock"),
    Piece.Row(title = "Arrival", text = "Piensas al salir", meta = "1h 56", photo = "film1", icon = "clock"),
  )

  @Test
  fun aRowLeadsWithItsFigureAndDoesNotRepeatIt() {
    show(*films.map { it.copy(lead = RowLead.Figure) }.toTypedArray())
    rule.onAllNodesWithText("1h 48").assertCountEquals(1)
    // The figure stands before the title.
    assertTrue(rule.onNodeWithText("1h 48", useUnmergedTree = true).getUnclippedBoundsInRoot().left < rule.onNodeWithText("Ex Machina", useUnmergedTree = true).getUnclippedBoundsInRoot().left)
  }

  @Test
  fun aRowKeepsItsMetaAtTheEndOtherwise() {
    show(*films.toTypedArray())
    assertTrue(rule.onNodeWithText("1h 48", useUnmergedTree = true).getUnclippedBoundsInRoot().left > rule.onNodeWithText("Ex Machina", useUnmergedTree = true).getUnclippedBoundsInRoot().left)
  }

  @Test
  fun everyRowVariantDraws() {
    val rows = RowLead.entries.flatMap { l -> Emphasis.entries.flatMap { e -> PieceSize.entries.map { s -> films[0].copy(title = "$l $e $s", lead = l, emphasis = e, size = s, tone = Tone.Warn) } } }
    show(Piece.Group(children = rows))
    rule.onNodeWithText("Figure Solid Lg").assertExists()
    rule.onNodeWithText("Icon Ghost Sm").assertExists()
  }

  private val wheel = Piece.Callout(title = "Lo primero", text = "Aparta el coche del tráfico.", tone = Tone.Danger)

  @Test
  fun anOldCalloutStillDraws() {
    show(wheel, Piece.Callout(title = "Mañana, 1 mm", app = "calendar"))
    rule.onNodeWithText("Lo primero").assertExists()
    rule.onNodeWithText("Mañana, 1 mm").assertExists()
  }

  @Test
  fun aSmallCalloutFitsOnOneLine() {
    show(Piece.Callout(title = "Mañana, 1 mm", text = "lleva chaqueta", variant = CalloutVariant.Quiet, size = PieceSize.Sm))
    val title = rule.onNodeWithText("Mañana, 1 mm").getUnclippedBoundsInRoot()
    val text = rule.onNodeWithText("lleva chaqueta").getUnclippedBoundsInRoot()
    assertTrue("the text follows the title on its line", text.left > title.left && text.top < title.bottom)
  }

  @Test
  fun everyCalloutVariantDraws() {
    val all = CalloutVariant.entries.flatMap { v -> Emphasis.entries.flatMap { e -> PieceSize.entries.map { s -> wheel.copy(title = "$v $e $s", variant = v, emphasis = e, size = s) } } }
    show(Piece.Group(children = all))
    rule.onNodeWithText("Tinted Solid Lg").assertExists()
    rule.onNodeWithText("Quiet Ghost Sm").assertExists()
  }

  private val values = listOf(6.5, 7.2, 7.0, 6.1, 7.8)
  private val sleep = Piece.Metric(label = "Sueño esta semana", value = "6.9", unit = "h", note = "Media, meta 8 h", score = 0.6, values = values, labels = listOf("Lun", "Mar", "Mié", "Jue", "Vie"), max = 9.0, goal = 8.0, low = 3)
  private val steps = Piece.Metric(label = "Pasos esta semana", value = "7.814", unit = "pasos", values = listOf(7800.0, 7400.0, 5800.0, 8100.0, 8900.0, 7600.0, 9100.0), labels = listOf("L", "M", "X", "J", "V", "S", "D"), goal = 8000.0, highlight = 6, low = 2)

  @Test
  fun aMetricsMarkedValuesGroupTheirThousands() {
    show(steps)
    rule.onNodeWithText("5.800").assertExists()
    rule.onNodeWithText("9.100").assertExists()
  }

  @Test
  fun aMetricLineThatWouldBarelyMoveSaysWhereItsAxisStarts() {
    show(sleep.copy(variant = MetricVariant.Line))
    rule.onNodeWithText("goal 8 h").assertExists()
    rule.onNodeWithText("axis starts at", substring = true).assertExists()
    rule.onNodeWithContentDescription("Sueño esta semana: rising, from 6.5 h to 7.8 h", substring = true).assertExists()
  }

  @Test
  fun aMetricLineFromZeroSaysNothingMore() {
    show(steps.copy(variant = MetricVariant.Line))
    rule.onNodeWithText("goal 8.000 pasos").assertExists()
    rule.onNodeWithText("axis starts at", substring = true).assertDoesNotExist()
  }

  @Test
  fun everyMetricVariantDraws() {
    show(Piece.Group(children = MetricVariant.entries.flatMap { v -> Emphasis.entries.map { e -> sleep.copy(label = "$v $e", variant = v, emphasis = e) } }))
    rule.onNodeWithText("Line Solid").assertExists()
    rule.onNodeWithText("Bars Ghost").assertExists()
  }

  private val porto = listOf(
    CarouselItem(title = "Livraria Lello", text = "Sube temprano o habrá cola", meta = "9:00", photo = "museum"),
    CarouselItem(title = "Torre dos Clérigos", text = "225 escalones, la mejor vista", photo = "coast"),
    CarouselItem(title = "Estação de São Bento", text = "Los azulejos del vestíbulo", photo = "cinema"),
  )

  @Test
  fun stepsAreNumberedInOrder() {
    show(Piece.Carousel(items = porto, variant = CarouselVariant.Steps))
    listOf("1", "2").forEach { rule.onNodeWithText(it).assertExists() }
    rule.onNodeWithText("9:00").assertExists()
  }

  @Test
  fun stepsWithoutPhotosCarryTheirNumberInstead() {
    show(Piece.Carousel(items = porto.map { it.copy(photo = null) }, variant = CarouselVariant.Steps))
    rule.onNodeWithText("1").assertExists()
  }

  @Test
  fun leadPutsTheFirstInFrontAndTheRestBelow() {
    val gloves = listOf(
      CarouselItem(title = "Everlast Elite 2", text = "12 oz", meta = "49 €", photo = "glove0"),
      CarouselItem(title = "Venum Challenger", text = "14 oz", photo = "glove1"),
      CarouselItem(title = "Guantes de saco", text = "10 oz", meta = "19 €", photo = "glove2"),
    )
    show(Piece.Carousel(items = gloves, variant = CarouselVariant.Lead))
    val first = rule.onNodeWithText("Everlast Elite 2", useUnmergedTree = true).getUnclippedBoundsInRoot()
    val second = rule.onNodeWithText("Venum Challenger", useUnmergedTree = true).getUnclippedBoundsInRoot()
    assertTrue(second.top > first.bottom)
    rule.onNodeWithText("19 €").assertDoesNotExist() // The ones below carry no chip.
  }

  @Test
  fun everyCarouselSizeDraws() {
    show(Piece.Group(children = (CarouselVariant.entries + listOf(null)).flatMap { v -> PieceSize.entries.map { s -> Piece.Carousel(items = porto.map { it.copy(title = "${it.title} $v $s") }, variant = v, size = s) } }))
    rule.onNodeWithText("Livraria Lello Steps Sm").assertExists()
  }
}
