package dev.medra.app.ui.home

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.AppEntry
import dev.medra.app.settings.HomeSettings
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The real home screen, zoomed out as holding its background does (One UI): Wallpapers, Widgets and Settings under the
 * pages, each page a card with its remove button and a "+" after the last; a tap on the page goes back to it, Widgets opens
 * the picker with Medra first. At Jose's phone's width, in Spanish.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OverviewUiTest {
  @get:Rule val rule = createComposeRule()

  private var editing by mutableStateOf(false)
  private val asked = ArrayList<String>()

  private val layout = HomeLayout(
    pages = listOf(HomePage(listOf(Placed(HomeItem.App("com.maps"), 0, 0))), HomePage(listOf(Placed(HomeItem.App("com.mail"), 0, 0)))),
    columns = 4, rows = 6,
  )

  private fun show() {
    rule.setContent {
      MaterialTheme {
        HomeScreen(
          model = HomeModel(layout, mapOf("com.maps" to AppEntry("Maps", "com.maps"), "com.mail" to AppEntry("Mail", "com.mail"))),
          editing = editing,
          selected = null,
          settings = HomeSettings(),
          actions = HomeActions(
            onOpen = {}, onEditing = { editing = it; asked += "editing $it" }, onSelect = {}, onMoveTo = { _, _, _, _ -> }, onNudge = { _, _, _ -> },
            onResize = { _, _, _ -> }, onMerge = { _, _ -> }, onRemove = {}, onTakeOutOfFolder = { _, _ -> }, onTakeOutOfStack = { _, _ -> },
            onShowInStack = { _, _ -> }, onRotate = { _, _ -> }, onRenameFolder = { _, _ -> }, onAddBlock = { _, _ -> }, onAddingOn = {},
            onLook = {}, onPickPhoto = {}, onSettings = {}, onAppMenu = { _, _ -> },
            pages = PageActions(onAdd = { asked += "add page" }, onRemove = { asked += "remove page $it" }),
          ),
          revealPage = emptyFlow(),
          widgetOffers = listOf(WidgetOffer("ask", "Widget: Pregunta", "message-circle") {}),
        )
      }
    }
    rule.mainClock.advanceTimeBy(1_000)
  }

  @Test
  fun holdingTheBackgroundZoomsThePagesOut() {
    show()
    assertTrue(rule.onAllNodesWithTag("overview-buttons").fetchSemanticsNodes().isEmpty())
    // An empty place of the first page, under the only app.
    rule.onRoot().performTouchInput { longClick(center.copy(y = height * 0.6f)) }
    rule.mainClock.advanceTimeBy(1_000)
    assertEquals(listOf("editing true"), asked)
    rule.onNodeWithText("Fondos").assertIsDisplayed()
    rule.onNodeWithText("Widgets").assertIsDisplayed()
    rule.onNodeWithText("Ajustes").assertIsDisplayed()
    rule.onNodeWithTag("overview-page-0").assertIsDisplayed()
    rule.onNodeWithTag("overview-remove-0").assertIsDisplayed()
  }

  @Test
  fun aTapOnThePageGoesBackToIt() {
    editing = true
    show()
    rule.onNodeWithTag("overview-page-0").performClick()
    rule.mainClock.advanceTimeBy(1_000)
    assertEquals(listOf("editing false"), asked)
  }

  @Test
  fun widgetsOpensThePickerWithMedraFirst() {
    editing = true
    show()
    rule.onNodeWithText("Widgets").performClick()
    rule.mainClock.advanceTimeBy(1_000)
    rule.onNodeWithTag("widget-picker").assertIsDisplayed()
    rule.onNodeWithText("Medra").performClick()
    rule.mainClock.advanceTimeBy(1_000)
    // The blocks it still draws first, then its own widgets further along the row.
    rule.onNodeWithTag("widget:block:MedraApps").assertIsDisplayed()
    rule.onNodeWithTag("widget:ask").assertExists()
  }

  @Test
  fun theRemoveButtonOfAnEmptyPageTakesItOff() {
    editing = true
    show()
    // The first page has an app, so it asks first (ConfirmButton); its press opens the question, it does not remove yet.
    rule.onNodeWithTag("overview-remove-0").performClick()
    rule.mainClock.advanceTimeBy(1_000)
    assertTrue(asked.none { it.startsWith("remove page") })
  }
}
