package dev.medra.app.ui.home

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.Agent
import dev.medra.app.data.Conversation
import dev.medra.app.data.MedraApp
import dev.medra.app.data.Routine
import dev.medra.app.data.StoredTurn
import dev.medra.app.settings.MedraPageSettings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The Medra page drawn minimal and horizontal: a row per kind that slides sideways with "Ver más" in its header, taps going
 * through [targetOf], "Nueva" at the end of the conversations, the gear that opens Medra's settings, and the search.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
class MedraPageUiTest {
  @get:Rule val compose = createComposeRule()

  private val opened = mutableListOf<PageTarget>()
  private val seeAll = mutableListOf<PageKind>()
  private var settingsOpened = 0
  private var started = 0

  private fun talk(id: String, at: Long) = Conversation(id, "Charla $id", at, "Medra", "sparkles", listOf(StoredTurn("hola", "Vale")), agentId = "general", titleBy = "server")

  private val data = MedraPageData(
    conversations = (1..6).map { talk("c$it", it * 1000L) },
    agents = listOf(Agent("general", "Medra", "sparkles", "General", working = true), Agent("coach", "Entreno", "dumbbell", "Entrena")),
    routines = listOf(Routine("r1", "general", "Tu día", next = "2026-10-29T07:30:00", conversation = "x"), Routine("r2", "coach", "Semana", paused = true, conversation = "y")),
    apps = listOf(MedraApp("rounds", "Rondas", "timer", "rounds", "Rondas")),
  )

  private val settings = MedraPageSettings(rows = MedraPageSettings().rows + (PageKind.Conversations to 4))

  // With less motion the working agent's face stands still, so the test can go idle.
  private fun show() = compose.setContent {
    androidx.compose.runtime.CompositionLocalProvider(dev.medra.app.ui.motion.LocalMotion provides dev.medra.app.settings.MotionSettings().reducedIf(true)) {
      MaterialTheme {
        MedraPage(data, settings, MedraPageActions(onOpen = { opened += it }, onSeeAll = { seeAll += it }, onSettings = { settingsOpened++ }, onNew = { started++ }))
      }
    }
  }

  @Test
  fun every_kind_is_a_row_with_ver_mas_in_its_header() {
    show()
    for (kind in PageKind.entries) {
      compose.onNodeWithTag("medra-section-${kind.key}").performScrollTo().assertIsDisplayed()
      compose.onNodeWithTag("medra-see-all-${kind.key}").performScrollTo().performClick()
    }
    assertEquals(PageKind.entries, seeAll)
    // Four conversations of six, newest first.
    compose.onNodeWithTag("medra-row-c6").assertIsDisplayed()
    compose.onNodeWithTag("medra-row-c2").assertDoesNotExist()
  }

  @Test
  fun a_row_slides_sideways_to_nueva() {
    show()
    compose.onNodeWithTag("medra-row-c6").assertIsDisplayed()
    compose.onNodeWithTag("medra-strip-conversations").performTouchInput { swipeLeft() }
    compose.waitForIdle()
    compose.onNodeWithTag("medra-row-c6").assertIsNotDisplayed()
    compose.onNodeWithTag("medra-strip-conversations").performScrollToNode(hasTestTag("medra-page-new"))
    compose.onNodeWithTag("medra-page-new").assertIsDisplayed().performClick()
    assertEquals(1, started)
  }

  @Test
  fun a_paused_routine_says_so() {
    show()
    compose.onNodeWithText("en pausa").performScrollTo().assertIsDisplayed()
    compose.onNodeWithTag("medra-row-general").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun taps_go_through_the_one_rule() {
    show()
    compose.onNodeWithTag("medra-row-c6").performClick()
    compose.onNodeWithTag("medra-row-coach").performScrollTo().performClick()
    compose.onNodeWithTag("medra-row-rounds").performScrollTo().performClick()
    assertEquals(3, opened.size)
    assertEquals(PageTarget.App("rounds"), opened.last())
  }

  @Test
  fun the_gear_opens_settings_and_the_person_s_row_is_gone() {
    show()
    compose.onNodeWithTag("medra-page-me").assertDoesNotExist()
    compose.onNodeWithTag("medra-page-settings").assertIsDisplayed().performClick()
    assertEquals(1, settingsOpened)
  }

  @Test
  fun the_search_leaves_only_what_matches() {
    show()
    compose.onNode(hasSetTextAction()).performTextInput("rondas")
    compose.waitForIdle()
    compose.onNodeWithTag("medra-section-apps").assertIsDisplayed()
    compose.onNodeWithTag("medra-section-conversations").assertDoesNotExist()
    // One match is all there is: no "Ver más".
    compose.onNodeWithTag("medra-see-all-apps").assertDoesNotExist()
    compose.onNode(hasSetTextAction()).performTextInput("zzz")
    compose.onNodeWithText("Nada en Medra coincide con «rondaszzz»").assertIsDisplayed()
  }
}
