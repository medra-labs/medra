package dev.medra.app.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.AppEntry
import dev.medra.app.data.Trigger
import dev.medra.app.data.Wake
import dev.medra.app.settings.HomeSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

private fun wake(id: String, routine: String, outcome: String, summary: String? = null, question: String? = null) =
  Wake(
    id, "general", routine, routine, Trigger("time", slot = "${LocalDate.now()}T08:00+02:00"), "${LocalDate.now()}T08:00:05+02:00", "w_general_$routine", outcome,
    summary = summary, question = question, agentName = "Medra", agentIcon = "sparkles",
  )

/** The "while you were away" block: each routine's result as a card, what waits for permission marked, a tap opens the conversation. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class AwayBlockUiTest {
  @get:Rule val rule = createComposeRule()

  private val opened = ArrayList<Wake>()
  private var logs = 0

  private fun show(away: List<Wake>) {
    // The avatars breathe for as long as they are drawn, so the clock moves only when the test says so.
    rule.mainClock.autoAdvance = false
    rule.setContent {
      MaterialTheme {
        Box(Modifier.size(360.dp, 240.dp)) {
          BlockContent(
            BlockKind.Away, editing = false, feed = HomeFeed(away = away), minis = emptyList<AppEntry>(), look = HomeLook(), iconSize = 52.dp, recentWords = 6,
            actions = BlockActions(onWake = { opened += it }, onWakeLog = { logs++ }), dayCard = null,
          )
        }
      }
    }
    rule.mainClock.advanceTimeBy(1_000)
  }

  @Test
  fun `each result is a card, what waits says what it asks, and a tap opens its conversation`() {
    show(listOf(wake("k1", "Compra", "waiting", question = "Saving to a note"), wake("k2", "Agua", "done", summary = "Llevas 1,5 litros: vas bien.")))
    rule.onNodeWithText("While you were away").assertExists()
    rule.onNodeWithText("Waiting for your permission: Saving to a note").assertExists()
    rule.onNodeWithText("Llevas 1,5 litros: vas bien.").performClick()
    rule.mainClock.advanceTimeBy(500)
    assertEquals(listOf("k2"), opened.map { it.id })
    rule.onNodeWithText("While you were away").performClick()
    rule.mainClock.advanceTimeBy(500)
    assertEquals(1, logs)
  }

  @Test
  fun `with nothing yet it says what will show there`() {
    show(emptyList())
    rule.onNodeWithText("What your agents do on their own shows here.").assertExists()
  }
}

/** The block reaches a home made before it existed once, the first time a routine has done something. */
@OptIn(ExperimentalCoroutinesApi::class)
class AwayBlockPlacementTest {
  @org.junit.Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @org.junit.After fun tearDown() = Dispatchers.resetMain()

  @Test
  fun `a block is given once, and one taken off stays off`() {
    val old = HomeLayout(columns = 4, rows = 2, pages = listOf(HomePage(listOf(Placed(HomeItem.Block(BlockKind.Ask), 0, 0, 4, 1)))))
    val given = old.offerBlock(BlockKind.Away, 4 to 1)
    assertEquals(Placed(HomeItem.Block(BlockKind.Away), 1, 0, 4, 1), given.pages[0].items.last())
    assertTrue(BlockKind.Away in given.offeredBlocks)
    val removed = given.remove(blockHomeId(BlockKind.Away))
    assertEquals(removed, removed.offerBlock(BlockKind.Away, 4 to 1))
  }

  @Test
  fun `a new home starts with the block, so it is never given twice`() {
    val l = firstRun(emptyList(), HomeSettings())
    assertTrue(BlockKind.Away in l.blocks())
    assertTrue(BlockKind.Away in l.offeredBlocks)
  }

  @Test
  fun `the home reads what routines did and gives the block to a home that lacks it`() = runTest {
    val settings = HomeSettings(firstPage = emptyList(), dockSize = 0)
    val vm = HomeViewModel(
      object : dev.medra.app.data.AppsRepository { override suspend fun launchable() = emptyList<AppEntry>() },
      settings, io = Dispatchers.Main, ownScope = backgroundScope,
      away = { listOf(wake("k1", "Agua", "done", summary = "ok"), wake("k0", "Agua", "skipped")) },
    )
    vm.uiState.first { it is HomeUiState.Ready }
    advanceUntilIdle()
    assertEquals(listOf("k1"), vm.feed.value.away.map { it.id })
    val layout = (vm.uiState.value as HomeUiState.Ready).home.layout
    assertTrue(BlockKind.Away in layout.blocks())
  }
}
