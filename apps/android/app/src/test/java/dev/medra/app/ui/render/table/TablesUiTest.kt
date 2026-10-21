package dev.medra.app.ui.render.table

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.contract.Better
import dev.medra.app.contract.ColumnKind
import dev.medra.app.contract.CompareRow
import dev.medra.app.contract.Piece
import dev.medra.app.ui.render.PieceView
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The table and the comparison draw every option they offer, and the calls from before the options still draw. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
// Text is measured for real, so a table can tell whether its columns fit.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TablesUiTest {
  @get:Rule val rule = createComposeRule()

  private val planets = listOf(
    listOf("Mercurio", "4.879 km", "57,9 M km"),
    listOf("Venus", "12.104 km", "108,2 M km"),
    listOf("Tierra", "12.742 km", "149,6 M km"),
    listOf("Marte", "6.779 km", "227,9 M km"),
    listOf("Júpiter", "139.820 km", "778,5 M km"),
    listOf("Saturno", "116.460 km", "1.434 M km"),
    listOf("Urano", "50.724 km", "2.871 M km"),
    listOf("Neptuno", "49.244 km", "4.495 M km"),
  )
  private val columns = listOf("Planeta", "Diámetro", "Distancia")
  private val words = listOf(listOf("listo", "inteligente", "preparado"), listOf("vivo", "astuto", "con vida"), listOf("aburrido", "pesado, soso", "cansado del plan"))

  private fun show(piece: Piece) = rule.setContent { MaterialTheme { PieceView(piece) } }

  @Test
  fun anOldTableShowsEveryCell() {
    show(Piece.Table(columns = columns, rows = planets, caption = "Diámetro y distancia"))
    rule.onNodeWithText("Diámetro y distancia").assertExists()
    rule.onNodeWithText("Neptuno").assertExists()
    rule.onNodeWithText("4.495 M km").assertExists()
  }

  @Test
  fun aFoldShowsTheFirstRowsAndTheRestOpenInPlace() {
    show(Piece.Table(columns = columns, rows = planets, fold = 4))
    rule.onNodeWithText("Marte").assertExists()
    rule.onNodeWithText("Neptuno").assertDoesNotExist()
    rule.onNodeWithText("Show 4 more").performClick()
    rule.onNodeWithText("Neptuno").assertExists()
    rule.onNodeWithText("Show 4 more").assertDoesNotExist()
  }

  @Test
  fun barsAndAScaleDrawTheirFiguresWithoutALegend() {
    show(Piece.Table(columns = listOf("Planeta", "Diámetro", "Distancia"), rows = planets, kinds = listOf(ColumnKind.Text, ColumnKind.Bar, ColumnKind.Less), highlight = 2))
    rule.onNodeWithText("139.820 km").assertExists()
    rule.onNodeWithText("149,6 M km").assertExists()
    rule.onNodeWithText("worse").assertDoesNotExist() // The colour reads on its own: no worse-to-better legend.
    rule.onNodeWithText("better").assertDoesNotExist()
  }

  @Test
  fun aTableOfFiguresHasNoScaleToExplain() {
    show(Piece.Table(columns = columns, rows = planets))
    rule.onNodeWithText("worse").assertDoesNotExist()
  }

  @Test
  fun cardsRepeatTheColumnNamesInEveryRow() {
    show(Piece.Table(columns = listOf("Adjetivo", "Con ser", "Con estar"), rows = words, cards = true))
    rule.onAllNodesWithText("Con ser").assertCountEquals(3)
    rule.onNodeWithText("cansado del plan").assertExists()
  }

  @Test
  fun wordsThatDoNotFitBecomeCardsByThemselves() {
    val long = words.map { r -> listOf(r[0], "${r[1]}: es una persona que siempre", "${r[2]}: está a punto para salir ya") }
    show(Piece.Table(columns = listOf("Adjetivo", "Con ser", "Con estar"), rows = long))
    rule.onAllNodesWithText("Con ser").assertCountEquals(3)
  }

  @Test
  fun wordsThatFitStayATable() {
    show(Piece.Table(columns = listOf("A", "B", "C"), rows = listOf(listOf("x", "y", "z"))))
    rule.onAllNodesWithText("B").assertCountEquals(1)
  }

  @Test
  fun cardsCanBeTurnedOff() {
    val long = words.map { r -> listOf(r[0], "${r[1]}: es una persona que siempre", "${r[2]}: está a punto para salir ya") }
    show(Piece.Table(columns = listOf("Adjetivo", "Con ser", "Con estar"), rows = long, cards = false))
    rule.onAllNodesWithText("Con ser").assertCountEquals(1)
  }

  private val spending = listOf(
    listOf("Comida", "312 €", "78 %"),
    listOf("Transporte", "64 €", "53 %"),
    listOf("Ocio", "145 €", "121 %"),
    listOf("Gimnasio", "35 €", "100 %"),
    listOf("Ropa", "90 €", "150 %"),
  )

  @Test
  fun aColumnOfBarsTakesAboutHalfTheWidth() {
    show(Piece.Table(columns = listOf("Categoría", "Gastado", "Del presupuesto"), rows = spending, kinds = listOf(ColumnKind.Text, ColumnKind.Bar, ColumnKind.Less)))
    val bar = rule.onNodeWithText("Gastado").getUnclippedBoundsInRoot()
    assertTrue("the bar column is ${bar.width}", bar.width >= 135.dp) // Toward half of 360, as far as the other columns can spare without cutting a word.
    // The room comes from what the others can spare: no name is cut onto two lines.
    assertEquals(rule.onNodeWithText("Comida").getUnclippedBoundsInRoot().height, rule.onNodeWithText("Transporte").getUnclippedBoundsInRoot().height)
  }

  @Test
  fun aHeaderNeverWrapsAndFiguresAlignRight() {
    show(Piece.Table(columns = listOf("Categoría", "Gastado", "Del presupuesto"), rows = spending, kinds = listOf(ColumnKind.Text, ColumnKind.Bar, ColumnKind.Less)))
    val header = rule.onNodeWithText("Del presupuesto").getUnclippedBoundsInRoot()
    val name = rule.onNodeWithText("Categoría").getUnclippedBoundsInRoot()
    assertEquals("one line, as tall as a one-word header", name.height, header.height)
    // A figure's right edge meets its header's; a text's left edge meets its header's.
    val figure = rule.onNodeWithText("150 %").getUnclippedBoundsInRoot()
    assertEquals(header.right.value, figure.right.value, 1.5f)
    assertEquals(name.left.value, rule.onNodeWithText("Comida").getUnclippedBoundsInRoot().left.value, 1.5f)
  }

  private val phones = listOf("iPhone 15", "Pixel 8")

  @Test
  fun anOldCompareShowsItsWordsUnderTheNames() {
    show(Piece.Compare(columns = phones, rows = listOf(CompareRow("Chip", listOf("A16 Bionic", "Tensor G3"), best = 0))))
    rule.onAllNodesWithText("Pixel 8").assertCountEquals(1)
    rule.onNodeWithText("Tensor G3").assertExists()
    rule.onNodeWithText("worse").assertDoesNotExist()
  }

  @Test
  fun figuresWithAWinnerAndWordsAfterThemBecomeBarsWithTheWordsUnder() {
    show(Piece.Compare(columns = phones, rows = listOf(CompareRow("Batería", listOf("3.349 mAh, carga lenta", "4.575 mAh"), best = 1))))
    rule.onAllNodesWithText("Pixel 8").assertCountEquals(1)
    rule.onNodeWithText("3.349 mAh").assertExists()
    rule.onNodeWithText("carga lenta").assertExists()
    rule.onNodeWithText("worse").assertDoesNotExist() // The colour reads on its own: no worse-to-better legend.
  }

  @Test
  fun aRowThatKnowsWhichWayIsBetterBecomesBars() {
    show(
      Piece.Compare(
        columns = phones,
        rows = listOf(CompareRow("Batería", listOf("3.349 mAh", "4.575 mAh"), better = Better.More), CompareRow("Precio", listOf("800 €", "600 €"), better = Better.Less)),
      ),
    )
    // Each bar carries its option's name, so there is no header row.
    rule.onAllNodesWithText("Pixel 8").assertCountEquals(2)
    rule.onNodeWithText("less is better").assertExists()
    rule.onNodeWithText("worse").assertDoesNotExist() // The colour reads on its own: no worse-to-better legend.
  }

  @Test
  fun aBetterRowWithoutFiguresStaysWords() {
    show(Piece.Compare(columns = phones, rows = listOf(CompareRow("Vídeo", listOf("El mejor", "Correcto"), best = 0, better = Better.More))))
    rule.onNodeWithText("El mejor").assertExists()
    rule.onNodeWithText("worse").assertDoesNotExist()
  }

  @Test
  fun rowsPastTheFoldWaitAndAVerdictClosesIt() {
    val rows = (1..7).map { CompareRow("Fila $it", listOf("$it", "${it + 1}"), better = Better.More) }
    show(Piece.Compare(columns = phones, rows = rows, verdict = listOf("si grabas mucho vídeo", "si quieres batería")))
    rule.onNodeWithText("Fila 5").assertExists()
    rule.onNodeWithText("Fila 6").assertDoesNotExist()
    rule.onNodeWithText("si quieres batería").assertExists()
    rule.onNodeWithText("Show 2 more").performClick()
    rule.onNodeWithText("Fila 7").assertExists()
  }

  @Test
  fun aFoldTheModelGivesWinsAndAOneLineVerdictIsALine() {
    val rows = (1..4).map { CompareRow("Fila $it", listOf("a", "b")) }
    show(Piece.Compare(columns = phones, rows = rows, verdict = listOf("Depende de lo que uses más."), fold = 2))
    rule.onNodeWithText("Fila 3").assertDoesNotExist()
    rule.onNodeWithText("Show 2 more").assertExists()
    rule.onNodeWithText("Depende de lo que uses más.").assertExists()
  }
}
