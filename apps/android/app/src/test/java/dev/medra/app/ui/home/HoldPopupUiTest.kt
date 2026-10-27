package dev.medra.app.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.ui.motion.AnchoredMenuLayer
import dev.medra.app.ui.motion.HeldMenus
import dev.medra.app.ui.motion.MenuItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The popup an app's icon shows when it is held, drawn as the home draws it (heldMenuOf over AnchoredMenuLayer) at Jose's
 * phone's width in Spanish: the app's shortcuts first, then One UI's buttons with their names whole; a button does its
 * action, and holding a shortcut pins it.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HoldPopupUiTest {
  @get:Rule val rule = createComposeRule()

  private val menus = HeldMenus()
  private val ran = ArrayList<HoldAction>()
  private var opened = 0
  private var pinned = 0

  private fun show(kind: HoldKind, facts: HoldFacts = HoldFacts()) {
    rule.setContent {
      MaterialTheme {
        val words = HoldAction.entries.associateWith { stringResource(it.label) }
        val shortcuts = listOf(MenuItem("Ir a casa", "link", onHold = { pinned++ }) { opened++ }, MenuItem("Ir al trabajo", "link") { opened++ })
        Box(Modifier.fillMaxSize()) { AnchoredMenuLayer(menus) }
        androidx.compose.runtime.LaunchedEffect(Unit) {
          menus.show(heldMenuOf(holdOf(kind, facts), Rect(400f, 900f, 600f, 1150f), "Opciones de Maps", 0f, { words.getValue(it) }, { ran += it }, shortcuts))
        }
      }
    }
    rule.waitForIdle()
  }

  private fun cutTexts(): List<String> =
    rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { node ->
      val layouts = ArrayList<TextLayoutResult>()
      node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
      val layout = layouts.firstOrNull() ?: return@mapNotNull null
      val last = layout.lineCount - 1
      val text = layout.layoutInput.text.text
      text.takeIf { layout.isLineEllipsized(last) || layout.getLineEnd(last, visibleEnd = true) < text.trimEnd().length }
    }

  @Test
  fun anAppShowsItsShortcutsThenTheButtonsWholeInSpanish() {
    show(HoldKind.App)
    rule.onNodeWithText("Ir a casa").assertIsDisplayed()
    for (label in listOf("Seleccionar", "Quitar del inicio", "Información de la app", "Desinstalar")) rule.onNodeWithText(label).assertIsDisplayed()
    // The shortcuts sit above the buttons.
    val shortcut = rule.onNodeWithText("Ir a casa").fetchSemanticsNode().boundsInRoot
    val button = rule.onNodeWithText("Seleccionar").fetchSemanticsNode().boundsInRoot
    assertTrue(shortcut.bottom <= button.top)
    assertEquals(emptyList<String>(), cutTexts())
    rule.onNodeWithTag("hold:AppInfo").performClick()
    rule.waitForIdle()
    assertEquals(listOf(HoldAction.AppInfo), ran)
    assertNull(menus.current)
  }

  @Test
  fun aTapOnAShortcutOpensItAndAHoldPinsIt() {
    show(HoldKind.App)
    rule.onNodeWithText("Ir al trabajo").performClick()
    rule.waitForIdle()
    assertEquals(1, opened)
    show2()
    rule.onNodeWithText("Ir a casa").performTouchInput { longClick() }
    rule.waitForIdle()
    assertEquals(1, pinned)
    assertEquals(1, opened)
  }

  private fun show2() {
    rule.runOnUiThread {
      menus.show(heldMenuOf(holdOf(HoldKind.App), Rect(400f, 900f, 600f, 1150f), "Opciones de Maps", 0f, { it.name }, { ran += it }, listOf(MenuItem("Ir a casa", "link", onHold = { pinned++ }) { opened++ })))
    }
    rule.waitForIdle()
  }

  @Test
  fun aWidgetShowsRemoveAndItsSettings() {
    show(HoldKind.Widget, HoldFacts(configurable = true))
    rule.onNodeWithText("Quitar").assertIsDisplayed()
    rule.onNodeWithText("Ajustes del widget").performClick()
    rule.waitForIdle()
    assertEquals(listOf(HoldAction.WidgetSettings), ran)
  }
}
