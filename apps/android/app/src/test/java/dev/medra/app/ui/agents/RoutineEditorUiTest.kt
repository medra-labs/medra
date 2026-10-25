package dev.medra.app.ui.agents

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.Agent
import dev.medra.app.data.EventRule
import dev.medra.app.data.Routine
import dev.medra.app.data.RoutineResult
import dev.medra.app.data.Schedule
import dev.medra.app.data.Wake
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A routine written in its editor as a person would: what the editor hands to save, and what it says when something is missing. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class RoutineEditorUiTest {
  @get:Rule val rule = createComposeRule()

  private val saved = ArrayList<RoutineDraft>()

  private fun show(initial: RoutineDraft = RoutineDraft()) {
    rule.setContent {
      MaterialTheme {
        Column(Modifier.verticalScroll(rememberScrollState())) {
          RoutineEditor(initial, refused = null, onSave = { saved += it; true }, onClose = {}, advanced = setOf("cron"), startAdvanced = initial.whenKind == WhenKind.Cron)
        }
      }
    }
  }

  @Test
  fun `a new routine on weekdays that also listens to one app is saved as the person wrote it`() {
    show()
    rule.onNodeWithTag("routine-name").performTextInput("Agua")
    rule.onNodeWithTag("routine-prompt").performTextInput("Mira cómo voy con el agua.")
    // "When" opens in its row, the chosen one with a check.
    rule.onNodeWithText("When").performClick()
    rule.onNodeWithText("Weekdays").performClick()
    // The time is a row that opens the system's time picker; Done keeps what it shows.
    rule.onNodeWithTag("routine-at", useUnmergedTree = true).assertTextEquals("08:00")
    rule.onNodeWithTag("routine-at-row").performScrollTo().performClick()
    rule.onNodeWithTag("routine-at-done").performClick()
    rule.onNodeWithTag("routine-at", useUnmergedTree = true).assertTextEquals("08:00")
    rule.onNodeWithText("An entry is added in an app").performScrollTo().performClick()
    rule.onNodeWithTag("routine-match-app_entry").performScrollTo().performTextInput("agua")
    rule.onNodeWithTag("routine-save").performScrollTo().performClick()
    rule.waitUntil(3_000) { saved.isNotEmpty() }
    val draft = saved.single()
    assertEquals(Schedule("weekdays", at = "08:00"), draft.schedule())
    assertEquals(listOf(EventRule("app_entry", mapOf("app" to "agua"))), draft.rules())
    assertEquals("Agua", draft.name)
  }

  @Test
  fun `a routine with nothing to wake it is not saved and says why`() {
    show(RoutineDraft(name = "Agua", prompt = "p"))
    rule.onNodeWithText("When").performClick()
    rule.onNodeWithText("No time").performClick()
    rule.onNodeWithTag("routine-save").performScrollTo().performClick()
    rule.onNodeWithText("Choose a time or an event that wakes it.").performScrollTo()
    assertTrue(saved.isEmpty())
  }

  @Test
  fun `cron is not a choice under When, and a routine that uses it opens with its expression in Advanced`() {
    show(RoutineDraft(name = "Agua", prompt = "p", whenKind = WhenKind.Cron, cron = "0 8 * * 1-5"))
    rule.onNodeWithText("Cron").assertDoesNotExist()
    rule.onNodeWithText("This routine uses a cron expression. It is under Advanced.").assertExists()
    rule.onNodeWithTag("routine-cron").performScrollTo().assertTextEquals("0 8 * * 1-5")
    rule.onNodeWithTag("routine-cron").performTextClearance()
    rule.onNodeWithTag("routine-cron").performTextInput("30 7 * * *")
    rule.onNodeWithTag("routine-save").performScrollTo().performClick()
    rule.waitUntil(3_000) { saved.isNotEmpty() }
    assertEquals(Schedule("cron", cron = "30 7 * * *"), saved.single().schedule())
  }

  @Test
  fun `a new routine keeps Advanced folded, and a cron written there takes over from the choices`() {
    show(RoutineDraft(name = "Agua", prompt = "p"))
    rule.onNodeWithTag("routine-cron").assertDoesNotExist()
    rule.onNodeWithTag("routine-advanced").performScrollTo().performClick()
    rule.onNodeWithTag("routine-cron").performScrollTo().performTextInput("0 9 * * 6")
    rule.onNodeWithTag("routine-save").performScrollTo().performClick()
    rule.waitUntil(3_000) { saved.isNotEmpty() }
    assertEquals(Schedule("cron", cron = "0 9 * * 6"), saved.single().schedule())
  }

  @Test
  fun `every few hours keeps its own fields`() {
    show(RoutineDraft(name = "Agua", prompt = "p"))
    rule.onNodeWithText("When").performClick()
    rule.onNodeWithText("Every few hours").performClick()
    rule.onNodeWithTag("routine-every").performTextClearance()
    rule.onNodeWithTag("routine-every").performTextInput("3")
    rule.onNodeWithTag("routine-save").performScrollTo().performClick()
    rule.waitUntil(3_000) { saved.isNotEmpty() }
    assertEquals(Schedule("hours", every = 3, start = "08:00", end = "20:00"), saved.single().schedule())
  }
}

/** The view model behind the routines screen, against a stand-in of the server. */
@OptIn(ExperimentalCoroutinesApi::class)
class RoutinesViewModelTest {
  private class Server : RoutinesApi {
    val routines = ArrayList<Routine>()
    val bodies = ArrayList<String>()
    var woken = 0
    var refuse: String? = null

    override suspend fun list(agent: String) = routines.toList()

    override suspend fun create(agent: String, body: String): RoutineResult {
      bodies += body
      refuse?.let { return RoutineResult.Refused(it) }
      val r = Routine("r${routines.size + 1}", agent, "n", "p", Schedule("day", at = "08:00"), conversation = "w")
      routines += r
      return RoutineResult.Saved(r)
    }

    override suspend fun update(agent: String, id: String, body: String): RoutineResult {
      bodies += body
      val i = routines.indexOfFirst { it.id == id }
      if (body.contains("\"paused\":true")) routines[i] = routines[i].copy(paused = true)
      return RoutineResult.Saved(routines[i])
    }

    override suspend fun delete(agent: String, id: String) = routines.removeIf { it.id == id }

    override suspend fun wake(agent: String, id: String): Boolean { woken++; return true }

    override suspend fun log(agent: String?): List<Wake> = emptyList()

    override suspend fun agent(id: String) = Agent(id, "Medra", "sparkles", "")
  }

  @org.junit.Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @org.junit.After fun tearDown() = Dispatchers.resetMain()

  @Test
  fun `a routine is made, paused, woken and deleted, and the list follows the server`() = runTest {
    val server = Server()
    val vm = RoutinesViewModel("general", server)
    advanceUntilIdle()
    assertEquals(emptyList<Routine>(), vm.state.value.routines)
    assertEquals("Medra", vm.state.value.agent?.name)

    vm.toggle(NEW_ROUTINE)
    assertFalse(vm.save(null, RoutineDraft(name = "", prompt = "p")).await())
    assertTrue(server.bodies.isEmpty())
    assertTrue(vm.save(null, RoutineDraft(name = "Mañana", prompt = "p")).await())
    advanceUntilIdle()
    assertEquals(null, vm.state.value.open)
    assertEquals(listOf("r1"), vm.state.value.routines!!.map { it.id })

    assertTrue(vm.setPaused("r1", true).await())
    advanceUntilIdle()
    assertTrue(vm.state.value.routines!!.single().paused)
    assertTrue(vm.wake("r1").await())
    assertEquals(1, server.woken)
    assertTrue(vm.delete("r1").await())
    advanceUntilIdle()
    assertEquals(emptyList<Routine>(), vm.state.value.routines)
  }

  @Test
  fun `what the server refuses stays in the card with its words`() = runTest {
    val server = Server().apply { refuse = "cron: not valid" }
    val vm = RoutinesViewModel("general", server)
    vm.toggle(NEW_ROUTINE)
    assertFalse(vm.save(null, RoutineDraft(name = "n", prompt = "p")).await())
    assertEquals(NEW_ROUTINE, vm.state.value.open)
    assertEquals("cron: not valid", vm.state.value.refused)
  }
}
