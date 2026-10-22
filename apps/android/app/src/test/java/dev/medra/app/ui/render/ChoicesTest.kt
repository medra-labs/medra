package dev.medra.app.ui.render

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.contract.Day
import dev.medra.app.contract.Layout
import dev.medra.app.contract.Piece
import dev.medra.app.contract.Slot
import dev.medra.app.contract.TabOption
import dev.medra.app.data.OpenUiScreen
import dev.medra.app.ui.chat.ChatTurn
import dev.medra.app.ui.chat.TurnView
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * What the person chose in a screen that answered back: every kind of element that tells the model shows it was chosen,
 * and the others of its group step back, from the turn's choices alone (so the same when the conversation opens again).
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class ChoicesTest {
  @get:Rule val rule = createComposeRule()

  @Test
  fun aLabelIsChosenSteppedBackOrPlainByItsGroup() {
    val chosen = mapOf("o:Rojo|Azul" to "Azul")
    assertEquals(ChoiceLook.Chosen, choiceLook(chosen, "o:Rojo|Azul", "Azul"))
    assertEquals(ChoiceLook.SteppedBack, choiceLook(chosen, "o:Rojo|Azul", "Rojo"))
    assertEquals(ChoiceLook.Plain, choiceLook(chosen, "o:Sí|No", "Sí"))
  }

  @Test
  fun buttonsAndRowsAreGroupedByTheirContainer() {
    val kids = listOf(Piece.Button(label = "Sí"), Piece.Text(text = "o"), Piece.Row(title = "Más tarde"))
    assertEquals("g:card1", containerGroup("card1", kids))
    assertEquals("g:Sí|Más tarde", containerGroup(null, kids))
  }

  private fun withPieces(vararg pieces: Piece) = ChatTurn("¿cuál?", screen = OpenUiScreen(Piece.Group(id = "root", children = pieces.toList()), emptyList()), working = false, complete = true)

  /** Each kind that answers back, with the group and the label a tap on it is kept as. */
  private val kinds: List<Triple<Piece, String, Pair<String, String>>> = listOf(
    Triple(Piece.Button(label = "Rojo"), "Rojo", "g:root" to "Rojo"),
    Triple(Piece.Chips(options = listOf(TabOption("Hoy"), TabOption("Mañana"))), "Mañana", optionsGroup(listOf("Hoy", "Mañana")) to "Mañana"),
    Triple(Piece.Choice(label = "Talla", options = listOf("S", "M"), selected = 0), "M", optionsGroup(listOf("S", "M")) to "M"),
    Triple(Piece.Tabs(options = listOf(TabOption("Uno"), TabOption("Dos"))), "Dos", optionsGroup(listOf("Uno", "Dos")) to "Dos"),
    Triple(Piece.Slots(items = listOf(Slot("10:00"), Slot("11:00"))), "11:00", optionsGroup(listOf("10:00", "11:00")) to "11:00"),
    Triple(Piece.Days(items = listOf(Day("lun", "20", 2), Day("mar", "21", 1))), "21", optionsGroup(listOf("lun 20", "mar 21")) to "mar 21"),
  )

  @Test
  fun everyKindThatAnswersBackKeepsItsTapAsAChoice() {
    // A row with no action is there to read (ui/render/Taps.kt), so it is beside them and keeps nothing.
    var turn by mutableStateOf(withPieces(*(kinds.map { it.first } + Piece.Row(title = "Hotel Mar")).toTypedArray()))
    val said = ArrayList<String>()
    val pressed = ArrayList<Pair<String, String>>()
    rule.setContent {
      MaterialTheme {
        TurnView(turn, canRetry = false, onSay = { said += it }, onTap = {}, onAnswer = {}, onOffer = { _, _ -> }, onRetry = {}, onPress = { group, label, act ->
          pressed += group to label
          act()
        })
      }
    }
    for ((_, text, _) in kinds) rule.onNodeWithText(text).performClick()
    rule.onNodeWithText("Hotel Mar").performClick()
    assertEquals(kinds.map { it.third }, pressed)
    assertEquals(kinds.size, said.size)
    // Kept in the turn, the chosen one says so and the one beside it does not.
    turn = turn.copy(chosen = kinds.associate { it.third })
    rule.waitForIdle()
    rule.onNodeWithText("Rojo").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    rule.onNodeWithText("Mañana").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    rule.onNodeWithText("Hoy").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
  }

  @Test
  fun afterAChoiceTheOtherOptionsStillAnswerSoThePersonCanChangeTheirMind() {
    // docs/DECISIONS.md, "Arrows on rows and the group after a choice": the ones not chosen step back, quieter, but stay live.
    val others = listOf("Azul" to Piece.Button(label = "Azul"), "Hoy" to Piece.Chips(options = listOf(TabOption("Hoy"), TabOption("Mañana"))), "S" to Piece.Choice(label = "Talla", options = listOf("S", "M"), selected = 1), "Uno" to Piece.Tabs(options = listOf(TabOption("Uno"), TabOption("Dos"))), "10:00" to Piece.Slots(items = listOf(Slot("10:00"), Slot("11:00"))))
    val turn = withPieces(*(listOf(Piece.Button(label = "Rojo")) + others.map { it.second }).toTypedArray())
      .copy(chosen = mapOf("g:root" to "Rojo", optionsGroup(listOf("Hoy", "Mañana")) to "Mañana", optionsGroup(listOf("S", "M")) to "M", optionsGroup(listOf("Uno", "Dos")) to "Dos", optionsGroup(listOf("10:00", "11:00")) to "11:00"))
    val said = ArrayList<String>()
    rule.setContent { MaterialTheme { TurnView(turn, canRetry = false, onSay = { said += it }, onTap = {}, onAnswer = {}, onOffer = { _, _ -> }, onRetry = {}) } }
    rule.onNodeWithText("Azul").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
    for ((text, _) in others) rule.onNodeWithText(text).performClick()
    assertEquals(others.map { it.first }, said)
  }

  @Test
  fun aTapThatGoesNowhereIsNoChoice() {
    val turn = withPieces(Piece.Group(layout = Layout.Row, children = listOf(Piece.Button(label = "Sí"), Piece.Button(label = "No"))))
    val pressed = ArrayList<String>()
    rule.setContent {
      MaterialTheme {
        // A scenario has no say: its buttons jump or do nothing, and keep nothing.
        dev.medra.app.ui.render.PieceView(turn.screen.piece!!)
      }
    }
    rule.onNodeWithText("Sí").performClick()
    assertEquals(emptyList<String>(), pressed)
  }
}
