package dev.medra.app.ui.home

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.Agent
import dev.medra.app.data.AwayEntry
import dev.medra.app.settings.BarSettings
import dev.medra.app.ui.agents.AgentStatus
import dev.medra.app.ui.agents.agentStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The bar's three buttons and the home button's states (docs/DECISIONS.md, "The bottom of the home is a dock and three
 * buttons"): one table over every state an agent can be in and every kind of entry that waits, and the gestures on Home.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class BottomBarTest {
  @get:Rule val compose = createComposeRule()

  private val agent = Agent("planner", "Planner", "calendar-clock", "Organiza tu semana")
  private fun entry(status: String) = AwayEntry(id = "e-$status", source = "routine", status = status)

  /** Every agent state, the entries beside it, and what the home button shows. */
  private val table: List<Triple<List<Agent>?, List<AwayEntry>, HomeButtonState>> = listOf(
    Triple(null, emptyList(), HomeButtonState.Rest),
    Triple(emptyList(), emptyList(), HomeButtonState.Rest),
    Triple(listOf(agent), emptyList(), HomeButtonState.Rest),
    Triple(listOf(agent.copy(failed = true)), emptyList(), HomeButtonState.Rest),
    Triple(listOf(agent.copy(paused = true, working = true)), emptyList(), HomeButtonState.Rest),
    Triple(listOf(agent.copy(working = true)), emptyList(), HomeButtonState.Working),
    Triple(listOf(agent.copy(waiting = true)), emptyList(), HomeButtonState.Waiting),
    // Waiting wins over another agent's work: only the person can move it on.
    Triple(listOf(agent.copy(working = true), agent.copy(id = "b", waiting = true)), emptyList(), HomeButtonState.Waiting),
    // A question left while the person was away waits too, whatever the agents say now.
    Triple(listOf(agent), listOf(entry("approval")), HomeButtonState.Waiting),
    Triple(listOf(agent.copy(working = true)), listOf(entry("done")), HomeButtonState.Working),
    Triple(null, listOf(entry("info")), HomeButtonState.Rest),
  )

  @Test
  fun the_home_button_shows_every_state_of_the_agents() {
    // The table holds every status an agent can have, and every state of the button.
    val statuses = table.flatMap { it.first.orEmpty() }.map(::agentStatus).toSet()
    assertEquals(AgentStatus.entries.toSet(), statuses)
    assertEquals(HomeButtonState.entries.toSet(), table.map { it.third }.toSet())
    table.forEach { (agents, away, shown) -> assertEquals("$agents $away", shown, homeButtonState(agents, away)) }
  }

  @Test
  fun a_touch_on_home_is_a_tap_a_hold_or_a_slide_up() {
    val s = BarSettings()
    val swipe = 90f
    val cases = listOf(
      // still going, under both limits: not decided yet
      Triple(Triple(100L, 0f, false), null, "pressing"),
      Triple(Triple(100L, 0f, true), HomeGesture.Tap, "a short press"),
      Triple(Triple(s.holdHomeMillis.toLong(), 0f, false), HomeGesture.Hold, "held long enough"),
      Triple(Triple(80L, swipe, false), HomeGesture.SwipeUp, "slid up"),
      Triple(Triple(80L, -swipe, true), HomeGesture.Tap, "slid down and let go"),
      Triple(Triple(s.holdHomeMillis + 10L, swipe + 1, false), HomeGesture.SwipeUp, "slid up while held"),
    )
    cases.forEach { (touch, expected, what) -> assertEquals(what, expected, homeGesture(touch.first, touch.second, touch.third, s.holdHomeMillis, swipe)) }
  }

  @Test
  fun by_default_only_holding_home_talks() {
    val s = BarSettings()
    assertEquals(false, s.swipeUpTalks)
    // With the slide off, the bar passes an endless distance: a slide up and let go is a tap, a hold still talks.
    val off = Float.POSITIVE_INFINITY
    assertEquals(HomeGesture.Tap, homeGesture(80L, 500f, true, s.holdHomeMillis, off))
    assertEquals(HomeGesture.Hold, homeGesture(s.holdHomeMillis.toLong(), 500f, false, s.holdHomeMillis, off))
  }

  @Test
  fun the_bar_is_open_apps_home_and_back_and_home_talks_only_when_held() {
    var home = 0
    var talk = 0
    var open = 0
    compose.setContent {
      MaterialTheme {
        MedraBar(BarSettings(), canGoBack = true, onBack = {}, onHome = { home++ }, onAllApps = {}, onOpenApps = { open++ }, onTalk = { talk++ })
      }
    }
    compose.onNodeWithContentDescription("Open apps").assertIsDisplayed().performClick()
    compose.onNodeWithContentDescription("Back").assertIsDisplayed()
    compose.onNodeWithTag("bar-home").performClick()
    compose.waitForIdle()
    assertEquals(1, open)
    assertEquals(1, home)
    compose.onNodeWithTag("bar-home").performTouchInput { down(center); advanceEventTime(BarSettings().holdHomeMillis + 100L); up() }
    compose.waitForIdle()
    assertEquals(1, talk)
    // A slide up from Home no longer talks by default (BarSettings.swipeUpTalks is off).
    compose.onNodeWithTag("bar-home").performTouchInput { swipeUp(startY = bottom, endY = top - 200f) }
    compose.waitForIdle()
    assertEquals(1, talk)
  }

  @Test
  fun home_says_an_agent_works_or_waits() {
    // The dot turns and Home hops for as long as it lasts, so the clock is moved by hand.
    compose.mainClock.autoAdvance = false
    var state by androidx.compose.runtime.mutableStateOf(HomeButtonState.Working)
    compose.setContent { MaterialTheme { MedraBar(BarSettings(), canGoBack = true, onBack = {}, onHome = {}, onAllApps = {}, home = state) } }
    compose.mainClock.advanceTimeBy(100)
    compose.onNodeWithTag("bar-home").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "An agent is working"))
    state = HomeButtonState.Waiting
    compose.mainClock.advanceTimeBy(100)
    compose.onNodeWithTag("bar-home").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "An agent is waiting for you"))
  }
}
