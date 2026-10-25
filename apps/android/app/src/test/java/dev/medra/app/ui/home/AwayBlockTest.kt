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
import dev.medra.app.contract.Tone
import dev.medra.app.data.AppEntry
import dev.medra.app.data.AwayAsk
import dev.medra.app.data.AwayBlock
import dev.medra.app.data.AwayChange
import dev.medra.app.data.AwayClient
import dev.medra.app.data.AwayEntry
import dev.medra.app.data.AwayOpens
import dev.medra.app.data.AwayRetry
import dev.medra.app.settings.AvatarState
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

private val today = "${LocalDate.now()}T08:00:05+02:00"

private fun entry(id: String, source: String, status: String, line: String, opens: AwayOpens = AwayOpens("conversation", "w_general_x"), ask: AwayAsk? = null, retry: AwayRetry? = null) =
  AwayEntry(id, source, status, title = "Compra", line = line, at = today, agentName = "Medra", agentIcon = "sparkles", opens = opens, conversation = opens.id, ask = ask, retry = retry)

/** What a tap opens and what the block does in place, for every kind of entry the server sends. */
class AwayLogicTest {
  @Test
  fun `one rule says what a tap opens, for every kind`() {
    val table = mapOf(
      AwayOpens("conversation", "c1") to AwayTarget.Conversation("c1", "general"),
      AwayOpens("app", "agua") to AwayTarget.App("agua"),
      AwayOpens("note", "Semana", at = 3) to AwayTarget.Note("Semana", 3),
      AwayOpens("known", "proposals") to AwayTarget.Known,
      AwayOpens("routine", "r1") to AwayTarget.Routine("r1", "general"),
      AwayOpens("routine", "") to AwayTarget.Home,
      AwayOpens("home") to AwayTarget.Home,
      AwayOpens("conversation", "") to AwayTarget.Home,
      AwayOpens("something new", "x") to AwayTarget.Home,
    )
    table.forEach { (opens, target) -> assertEquals(opens.toString(), target, awayTarget(entry("x", "routine", "done", "", opens))) }
  }

  @Test
  fun `a routine's line opens its agent's routines with that routine brought into view`() {
    assertEquals(dev.medra.app.Routines("alarm-clock", focus = "016aadeb"), routinesKey(AwayTarget.Routine("016aadeb", "alarm-clock")))
  }

  @Test
  fun `the avatar, the colour and the action follow the status`() {
    val ask = AwayAsk("ask_1", "Guardar en Compra", inPlace = true)
    val waiting = entry("a", "routine", "approval", "Espera tu sí", ask = ask)
    val card = entry("b", "run", "approval", "Te pregunta", ask = ask.copy(inPlace = false, kind = "questions"))
    val failed = entry("c", "routine", "failed", "No salió bien", retry = AwayRetry("general", "r1"))
    val done = entry("d", "delegated", "done", "Planner terminó")
    val info = entry("e", "app", "info", "Hizo la app Agua", AwayOpens("app", "agua"))
    assertEquals(listOf(AvatarState.Waiting, AvatarState.Waiting, AvatarState.Blocked, AvatarState.Done, AvatarState.Idle), listOf(waiting, card, failed, done, info).map(::awayAvatar))
    assertEquals(listOf(Tone.Warn, Tone.Warn, Tone.Danger, null, null), listOf(waiting, card, failed, done, info).map(::awayTone))
    assertEquals(listOf(AwayAction.Answer, AwayAction.None, AwayAction.Retry, AwayAction.None, AwayAction.None), listOf(waiting, card, failed, done, info).map(::awayAction))
    // Leaving the home sees everything shown but what waits for an answer.
    assertEquals(listOf("c", "d", "e"), seenOnLeave(listOf(waiting, card, failed, done, info)))
    // Opening an entry sees it and its conversation; one that waits stays until it is answered.
    assertEquals(listOf("d") to "w_general_x", seenOnOpen(done))
    assertEquals(emptyList<String>() to "w_general_x", seenOnOpen(waiting))
    assertEquals(listOf("e") to null, seenOnOpen(info))
  }

  @Test
  fun `a proposed change is approved or declined in place, and one made by itself is undone`() {
    val proposed = entry("p", "change", "approval", "Me lo pediste").copy(change = AwayChange("ch1", "new_agent", listOf("approve", "decline")))
    val made = entry("m", "change", "done", "Lo repites").copy(change = AwayChange("ch2", "new_skill", listOf("undo")))
    val gone = entry("g", "change", "done", "Ya decidido").copy(change = AwayChange("ch3", "new_skill", emptyList()))
    assertEquals(listOf(AwayAction.Answer, AwayAction.Undo, AwayAction.None), listOf(proposed, made, gone).map(::awayAction))
    assertEquals(listOf("approve", "decline"), listOf(true, false).map(::changeAnswer))
    // A proposal waits for the person, so leaving the home does not see it.
    assertEquals(listOf("m", "g"), seenOnLeave(listOf(proposed, made, gone)))
    val read = AwayClient.block("""{"entries": [{"id": "change:ch1:approval", "source": "change", "status": "approval", "title": "Agente nuevo: Entrevistas", "line": "Me lo pediste", "change": {"id": "ch1", "kind": "new_agent", "actions": ["approve", "decline"]}}]}""")
    assertEquals(AwayChange("ch1", "new_agent", listOf("approve", "decline")), read.entries.single().change)
  }

  @Test
  fun `the server's block is read, and what was seen is said in one body`() {
    val block = AwayClient.block(
      """{"entries":[{"id":"routine:k1:approval","source":"routine","status":"approval","title":"Compra","line":"Espera tu sí","at":"2026-10-22T08:00:05+02:00","agent":"general","agent_name":"Medra","agent_icon":"sparkles","opens":{"kind":"conversation","id":"w_general_ab"},"conversation":"w_general_ab","routine":"ab","ask":{"id":"ask_1","title":"Guardar","detail":"pan","kind":null,"in_place":true},"new_field":1}],"earlier":[]}""",
    )
    val first = block.entries.single()
    assertTrue(first.needsYou)
    assertEquals(true, first.ask?.inPlace)
    assertNull(first.retry)
    assertEquals("""{"ids":["a"],"conversation":"c1"}""", AwayClient.seenBody(listOf("a"), "c1"))
    assertEquals("""{"ids":[]}""", AwayClient.seenBody(emptyList(), null))
  }
}

/** The "while you were away" block: what waits for the person first, answered in place; a tap opens where it happened. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class AwayBlockUiTest {
  @get:Rule val rule = createComposeRule()

  private val opened = ArrayList<String>()
  private val answered = ArrayList<Pair<String, Boolean>>()
  private var logs = 0

  private fun show(away: List<AwayEntry>, height: androidx.compose.ui.unit.Dp = 240.dp) {
    // The avatars breathe for as long as they are drawn, so the clock moves only when the test says so.
    rule.mainClock.autoAdvance = false
    rule.setContent {
      MaterialTheme {
        Box(Modifier.size(360.dp, height)) {
          BlockContent(
            BlockKind.Away, editing = false, feed = HomeFeed(away = away), minis = emptyList<AppEntry>(), look = HomeLook(), iconSize = 52.dp, recentWords = 6,
            actions = BlockActions(
              onAway = { opened += it.id },
              onAnswer = { e, allow -> answered += e.id to allow; true },
              onWakeLog = { logs++ },
            ),
            dayCard = null,
          )
        }
      }
    }
    rule.mainClock.advanceTimeBy(1_000)
  }

  @Test
  fun `a permission is answered in place, and a tap opens where it happened`() {
    show(
      listOf(
        entry("w", "routine", "approval", "Waiting for your yes: Saving to a note", ask = AwayAsk("ask_1", "Saving to a note", inPlace = true)),
        entry("d", "routine", "done", "Llevas 1,5 litros: vas bien."),
      ),
    )
    rule.onNodeWithText("While you were away").assertExists()
    rule.onNodeWithText("Waiting for your yes: Saving to a note").assertExists()
    rule.onNodeWithContentDescription("Allow").performClick()
    rule.mainClock.advanceTimeBy(1_000)
    assertEquals(listOf("w" to true), answered)
    rule.onNodeWithText("Llevas 1,5 litros: vas bien.").performClick()
    rule.mainClock.advanceTimeBy(500)
    assertEquals(listOf("d"), opened)
    rule.onNodeWithText("While you were away").performClick()
    rule.mainClock.advanceTimeBy(500)
    assertEquals(1, logs)
  }

  @Test
  fun `a one-row block holds one entry whole, and says how many more, which open in a sheet`() {
    val long = "Waiting for your yes: Medra wants to save this idea to the note called Ideas"
    show(
      listOf(
        entry("w", "run", "approval", long, ask = AwayAsk("ask_1", "Saving", inPlace = true)),
        entry("d", "routine", "done", "Llevas 1,5 litros: vas bien."),
        entry("e", "app", "info", "Hizo la app Agua", AwayOpens("app", "agua")),
      ),
      height = 88.dp,
    )
    rule.onNodeWithText(long).assertExists()
    rule.onNodeWithText("Llevas 1,5 litros: vas bien.").assertDoesNotExist()
    rule.onNodeWithContentDescription("Show 2 more").performClick()
    rule.mainClock.advanceTimeBy(2_000)
    rule.onNodeWithText("Llevas 1,5 litros: vas bien.").assertExists()
    rule.onNodeWithText("Hizo la app Agua").assertExists()
  }

  @Test
  fun `a block with no room for any entry says how many to see, not how many more`() {
    show(listOf(entry("w", "run", "approval", "Waiting for your yes", ask = AwayAsk("ask_1", "Saving", inPlace = true))), height = 40.dp)
    rule.onNodeWithText("1 more", useUnmergedTree = true).assertDoesNotExist()
    rule.onNodeWithText("See 1", useUnmergedTree = true).assertExists()
    rule.onNodeWithContentDescription("See 1").assertExists()
  }

  @Test
  fun `an entry that goes while the block is drawn takes nothing down with it`() {
    val away = androidx.compose.runtime.mutableStateOf(listOf(entry("d", "routine", "done", "Llevas 1,5 litros"), entry("e", "app", "info", "Hizo la app Agua", AwayOpens("app", "agua"))))
    rule.mainClock.autoAdvance = false
    rule.setContent {
      MaterialTheme {
        Box(Modifier.size(360.dp, 88.dp)) {
          BlockContent(BlockKind.Away, editing = false, feed = HomeFeed(away = away.value), minis = emptyList<AppEntry>(), look = HomeLook(), iconSize = 52.dp, recentWords = 6, actions = BlockActions(), dayCard = null)
        }
      }
    }
    rule.mainClock.advanceTimeBy(1_000)
    away.value = away.value.take(1)
    rule.mainClock.advanceTimeBy(1_000)
    rule.onNodeWithText("Llevas 1,5 litros").assertExists()
    away.value = emptyList()
    rule.mainClock.advanceTimeBy(1_000)
    rule.onNodeWithText("What your agents do on their own shows here.").assertExists()
  }

  @Test
  fun `with nothing yet it says what will show there`() {
    show(emptyList())
    rule.onNodeWithText("What your agents do on their own shows here.").assertExists()
  }
}

/** The block reaches a home made before it existed once, the first time an agent has done something. */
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
  fun `the home reads the block in the server's order, gives it to a home that lacks it, and says what was seen`() = runTest {
    val settings = HomeSettings(firstPage = emptyList(), dockSize = 0)
    val seen = ArrayList<Pair<List<String>, String?>>()
    val waiting = entry("w", "routine", "approval", "Espera", ask = AwayAsk("ask_1", inPlace = true))
    val done = entry("d", "routine", "done", "ok")
    val vm = HomeViewModel(
      object : dev.medra.app.data.AppsRepository { override suspend fun launchable() = emptyList<AppEntry>() },
      settings, io = Dispatchers.Main, ownScope = backgroundScope,
      away = { AwayBlock(listOf(waiting, done)) },
      awaySeen = { ids, conversation -> seen += ids to conversation },
    )
    vm.uiState.first { it is HomeUiState.Ready }
    advanceUntilIdle()
    assertEquals(listOf("w", "d"), vm.feed.value.away.map { it.id })
    val layout = (vm.uiState.value as HomeUiState.Ready).home.layout
    assertTrue(BlockKind.Away in layout.blocks())
    // Leaving the home with both on screen sees the one that does not wait.
    vm.showingAway(listOf("w", "d"))
    vm.leftHome()
    // The view model works in the background scope, which advanceUntilIdle leaves alone.
    testScheduler.runCurrent()
    assertEquals(listOf(listOf("d") to null), seen)
    // Opening one sees it and its conversation, and it leaves the block at once.
    vm.openedAway(done)
    testScheduler.runCurrent()
    assertEquals(listOf("d") to "w_general_x", seen.last())
    assertEquals(listOf("w"), vm.feed.value.away.map { it.id })
  }
}
