package dev.medra.app.ui.home

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.settings.HomeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The home's Customize panel over a stand-in home with a dock at the bottom, at Jose's phone's width (1080 px at 480 dpi
 * is 360 dp). Customize was hidden under the dock, drags went through it and moved the home, and labels were cut in
 * Spanish; these check the panel itself on every tab. Where the real home stacks it is checked on the emulator
 * (scripts/chat-smoke.sh takes the screenshots).
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
// Text is measured with the real fonts, so a label that does not fit is caught as it would be on the phone.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CustomizePanelUiTest {
  @get:Rule val rule = createComposeRule()

  /** A photo wallpaper the panel can point to, outside the project. */
  private val photo = java.io.File.createTempFile("wallpaper", ".jpg").apply { deleteOnExit() }.path
  private var homeMoved = 0
  private var dockTouched = 0
  private var settingsOpened = 0
  private var tab by mutableStateOf(CustomizeTab.Wallpaper)

  /** The longest the panel gets: tinted icons (the tints row) and a photo wallpaper (the dim slider and Change photo). */
  private fun showOverHome() {
    rule.mainClock.autoAdvance = false
    rule.setContent {
      MaterialTheme {
        // As HomeScreen lays it out: the pages, the strip over them that turns pages while Customize is open, the dock,
        // and the panel last, on top of all of them.
        Box(Modifier.fillMaxSize()) {
          Box(Modifier.fillMaxSize().pointerInput(Unit) { detectDragGestures { _, _ -> homeMoved++ } })
          Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(120.dp).pointerInput(Unit) {
            awaitPointerEventScope { while (true) { awaitPointerEvent(); dockTouched++ } }
          })
          CustomizePanel(
            visible = true,
            look = HomeLook(iconStyle = IconStyle.Tinted, wallpaper = Wallpaper.Photo, photo = photo),
            settings = HomeSettings(),
            samples = emptyList(),
            tab = tab,
            onTab = { tab = it },
            onLook = {},
            onLookPreview = {},
            onPickPhoto = {},
            onSettings = { settingsOpened++ },
            onDismiss = {},
            modifier = Modifier.align(Alignment.BottomCenter),
          )
        }
      }
    }
    settle()
  }

  private fun settle() = rule.mainClock.advanceTimeBy(2_000)

  /** Every text on screen whose words do not all fit: cut at the end, ellipsized, or beyond its lines. */
  private fun cutTexts(): List<String> =
    rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { node ->
      val layouts = ArrayList<TextLayoutResult>()
      node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
      val layout = layouts.firstOrNull() ?: return@mapNotNull null
      val last = layout.lineCount - 1
      val text = layout.layoutInput.text.text
      val cut = layout.isLineEllipsized(last) || layout.getLineEnd(last, visibleEnd = true) < text.trimEnd().length ||
        layout.multiParagraph.width < layout.multiParagraph.maxIntrinsicWidth && layout.lineCount == 1 && layout.layoutInput.softWrap.not()
      text.takeIf { cut }
    }

  @Test
  fun everyTabFitsAndItsLastChoiceIsReached() {
    showOverHome()
    rule.onNodeWithText("Photo").performScrollTo().assertIsDisplayed()
    rule.onNodeWithText("Choose another photo", substring = true, ignoreCase = true).assertIsDisplayed()
    rule.onNodeWithText("Icons").performClick(); settle()
    rule.onNodeWithText("Show app names").assertIsDisplayed()
    rule.onNodeWithText("Theme").performClick(); settle()
    rule.onNodeWithContentDescription("Medra settings").performClick()
    assertEquals(1, settingsOpened)
    assertEquals(0, dockTouched)
  }

  @Test
  fun aDragOnThePanelDoesNotMoveTheHome() {
    showOverHome()
    rule.onNodeWithText("Customize").performTouchInput { swipeLeft() }
    rule.onNodeWithText("Customize").performTouchInput { swipeRight() }
    rule.onNodeWithText("Customize").performTouchInput { swipeUp() }
    settle()
    assertEquals(0, homeMoved)
    assertEquals(0, dockTouched)
  }

  @Test
  @Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
  fun noLabelIsCutInSpanishAt360dpOnAnyTab() {
    showOverHome()
    rule.onNodeWithText("Personalizar").assertIsDisplayed()
    val cut = ArrayList<String>()
    for (each in CustomizeTab.entries) {
      rule.runOnUiThread { tab = each }
      settle()
      assertTrue("no texts on $each", rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes().size > 3)
      cut += cutTexts().map { "$each: $it" }
    }
    assertEquals("labels cut at 360 dp in Spanish", emptyList<String>(), cut)
    // Nothing is left in English either.
    for (english in listOf("Customize", "Icons", "Wallpaper", "Done")) assertTrue(english, rule.onAllNodesWithText(english).fetchSemanticsNodes().isEmpty())
  }
}
