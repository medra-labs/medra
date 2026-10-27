package dev.medra.app.ui.home

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.Conversation
import dev.medra.app.settings.OpenAppsSettings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Swiping a card of Open apps up (docs/DECISIONS.md, Open): short of `dismissDp` it goes back to its place, past it or flung
 * faster than `dismissVelocityDp` it flies off and is taken away; Close all takes every card, and nothing left says so.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class OpenAppsSwipeTest {
  @get:Rule val compose = createComposeRule()

  private val settings = OpenAppsSettings()
  private fun chat(id: String) = OpenCard.Chat(Conversation(id, "Chat $id", 0L, "Medra", "message-circle", emptyList(), agentId = "general"))

  private val gone = mutableListOf<String>()
  private val closedAll = mutableListOf<List<String>>()
  private var cards by mutableStateOf(listOf<OpenCard>(chat("a")))

  private fun show() = compose.setContent {
    MaterialTheme {
      OpenAppsView(
        true, cards, settings,
        OpenAppsActions(
          onOpen = {},
          onDismiss = { card -> gone += card.key; cards = cards - card },
          onDismissAll = { all -> closedAll += all.map { it.key }; cards = emptyList() },
          onClose = {},
        ),
        HomeLook(),
      )
    }
  }

  private fun top() = compose.onNodeWithTag("open-card").fetchSemanticsNode().boundsInRoot.top

  private fun swipe(dp: Int, millis: Long) = compose.onNodeWithTag("open-card").performTouchInput {
    val px = dp.dp.toPx()
    swipeUp(startY = bottom - 20f, endY = bottom - 20f - px, durationMillis = millis)
  }

  @Test
  fun a_short_slow_push_goes_back_and_keeps_the_card() {
    show()
    val before = top()
    swipe(settings.dismissDp / 2, 800)
    compose.waitForIdle()
    assertEquals(emptyList<String>(), gone)
    assertEquals(before, top(), 1f)
  }

  @Test
  fun past_the_distance_the_card_flies_off_and_is_taken_away() {
    show()
    swipe(settings.dismissDp * 2, 800)
    compose.waitForIdle()
    assertEquals(listOf("chat:a"), gone)
    compose.onNodeWithTag("open-apps-empty", useUnmergedTree = true).assertExists()
  }

  @Test
  fun a_quick_flick_leaves_however_short_it_is() {
    show()
    swipe(settings.dismissDp / 2, 40)
    compose.waitForIdle()
    assertEquals(listOf("chat:a"), gone)
  }

  @Test
  fun close_all_takes_every_card_once() {
    cards = listOf(chat("a"), chat("b"), chat("c"), chat("d"), chat("e"))
    show()
    compose.onNodeWithTag("open-apps-clear").performClick()
    // The cards in view fly off in turn first.
    compose.mainClock.advanceTimeBy((settings.dismissMillis + 6 * settings.clearStaggerMillis + 200).toLong())
    compose.waitForIdle()
    // Every card, the ones out of view too, in one go; none taken away twice on its own.
    assertEquals(listOf(listOf("chat:a", "chat:b", "chat:c", "chat:d", "chat:e")), closedAll)
    assertEquals(emptyList<String>(), gone)
    compose.onNodeWithTag("open-apps-empty", useUnmergedTree = true).assertExists()
  }
}
