package dev.medra.app.ui.home

import dev.medra.app.data.DayCard
import dev.medra.app.data.DayCardResult
import dev.medra.app.data.DayCardSource
import dev.medra.app.data.MorningChange
import dev.medra.app.data.MorningClient
import dev.medra.app.data.MorningSource
import dev.medra.app.data.MorningState
import dev.medra.app.data.shiftTime
import dev.medra.app.settings.DayCardSettings
import dev.openui.lang.Library
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DueToLoadTest {
  private val settings = DayCardSettings(askAgainAfterMinutes = 60, retryAfterMinutes = 5)
  private val day = LocalDate.of(2026, 10, 18)
  private val minute = 60_000L

  @Test fun loadsTheFirstTime() = assertTrue(dueToLoad(settings, null, day, 0, inFlight = false))

  @Test fun neverWhenOffOrAlreadyAsking() {
    assertFalse(dueToLoad(settings.copy(enabled = false), null, day, 0, inFlight = false))
    assertFalse(dueToLoad(settings, null, day, 0, inFlight = true))
  }

  @Test fun aCardThatWorkedWaitsForTheInterval() {
    val last = DayCardAttempt(day, 0, worked = true)
    assertFalse(dueToLoad(settings, last, day, 59 * minute, false))
    assertTrue(dueToLoad(settings, last, day, 60 * minute, false))
  }

  @Test fun aMissIsTriedAgainSooner() {
    val last = DayCardAttempt(day, 0, worked = false)
    assertFalse(dueToLoad(settings, last, day, 4 * minute, false))
    assertTrue(dueToLoad(settings, last, day, 5 * minute, false))
  }

  @Test fun aNewDayAlwaysLoads() = assertTrue(dueToLoad(settings, DayCardAttempt(day, 0, true), day.plusDays(1), 1, false))

  @Test fun zeroMinutesMeansOncePerDay() {
    val once = settings.copy(askAgainAfterMinutes = 0)
    val last = DayCardAttempt(day, 0, worked = true)
    assertFalse(dueToLoad(once, last, day, 24 * 60 * minute, false))
    assertTrue(dueToLoad(once, last, day.plusDays(1), 0, false))
  }

  @Test fun onlyTodaysCardIsKeptWhenTheBackendIsGone() {
    val card = DayCard("2026-10-18", "root = Reply([])", "t")
    assertEquals(card, keptOnMiss(card, day))
    assertNull(keptOnMiss(card, day.plusDays(1)))
    assertNull(keptOnMiss(null, day))
  }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DayCardViewModelTest {
  private val library = Library.parse(File("../../../packages/library/generated/library.json").readText())
  private val day = LocalDate.of(2026, 10, 18)
  private var clock = 0L
  private val card = DayCard("2026-10-18", "root = Reply([h])\nh = Hero(\"sun\", \"Sunday\", \"Nothing planned\")", "t1")

  private class Source(var today: DayCardResult, var refresh: DayCardResult = DayCardResult.TooSoon, val gate: CompletableDeferred<Unit>? = null) : DayCardSource {
    var asked = 0
    override suspend fun today(): DayCardResult { asked++; gate?.await(); return today }
    override suspend fun refresh() = refresh
  }

  private fun model(source: DayCardSource, settings: DayCardSettings = DayCardSettings()) =
    DayCardViewModel(source, settings, read = { text, send -> DayCardViewModel.readCard(library, text, send) }, today = { day }, now = { clock })

  @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @After fun tearDown() = Dispatchers.resetMain()

  @Test
  fun startsWithNothingAndShowsTheCardOnceItArrives() = runTest {
    val model = model(Source(DayCardResult.Card(card)))
    assertEquals(DayCardPhase.Hidden, model.state.value.phase)
    model.onShown()
    advanceUntilIdle()
    val state = model.state.value
    assertEquals(DayCardPhase.Shown, state.phase)
    assertNotNull(state.screen?.piece)
    assertTrue(state.fresh)
    model.arrived()
    assertFalse(model.state.value.fresh)
  }

  @Test
  fun showsALoadingLineWhileTheFirstCardIsAsked() = runTest {
    val gate = CompletableDeferred<Unit>()
    val model = model(Source(DayCardResult.Card(card), gate = gate))
    model.onShown()
    testScheduler.runCurrent()
    assertEquals(DayCardPhase.Loading, model.state.value.phase)
    gate.complete(Unit)
    advanceUntilIdle()
    assertEquals(DayCardPhase.Shown, model.state.value.phase)
  }

  @Test
  fun hidesWhenTheBackendHasNoCard() = runTest {
    val model = model(Source(DayCardResult.Missing))
    model.onShown()
    advanceUntilIdle()
    assertEquals(DayCardState(), model.state.value)
  }

  @Test
  fun hidesWhenTheBackendIsNotThere() = runTest {
    val model = model(Source(DayCardResult.Unavailable))
    model.onShown()
    advanceUntilIdle()
    assertEquals(DayCardPhase.Hidden, model.state.value.phase)
    assertNull(model.state.value.card)
  }

  @Test
  fun doesNotAskAgainBeforeTheIntervalAndKeepsTheCardWhenItFails() = runTest {
    val source = Source(DayCardResult.Card(card))
    val model = model(source)
    model.onShown(); advanceUntilIdle()
    model.onShown(); advanceUntilIdle()
    assertEquals(1, source.asked)
    source.today = DayCardResult.Unavailable
    clock += 181 * 60_000L
    model.onShown(); advanceUntilIdle()
    assertEquals(2, source.asked)
    assertEquals(DayCardPhase.Shown, model.state.value.phase)
    assertEquals(card, model.state.value.card)
  }

  @Test
  fun neverAsksWhenTheCardIsOff() = runTest {
    val source = Source(DayCardResult.Card(card))
    model(source, DayCardSettings(enabled = false)).also { it.onShown(); advanceUntilIdle() }
    assertEquals(0, source.asked)
  }

  @Test
  fun refreshingReplacesTheCardAndAMissLeavesItWithANote() = runTest {
    val source = Source(DayCardResult.Card(card))
    val model = model(source)
    model.onShown(); advanceUntilIdle()
    model.arrived()
    model.refresh(); advanceUntilIdle()
    assertTrue(model.state.value.refreshFailed)
    assertFalse(model.state.value.refreshing)
    assertEquals(card, model.state.value.card)
    source.refresh = DayCardResult.Card(card.copy(createdAt = "t2"))
    model.refresh(); advanceUntilIdle()
    assertEquals("t2", model.state.value.card?.createdAt)
    assertFalse(model.state.value.refreshFailed)
    assertTrue(model.state.value.fresh)
  }

  @Test
  fun aPieceThatSaysSomethingAsksAboutTheCard() = runTest {
    val model = model(Source(DayCardResult.Card(card)))
    model.onShown(); advanceUntilIdle()
    var heard: DayCardAsk? = null
    val job = backgroundScope.launch { heard = model.asks.first() }
    testScheduler.runCurrent()
    model.say("Tell me more")
    advanceUntilIdle()
    job.join()
    assertEquals(DayCardAsk("Tell me more", card.screen), heard)
  }

  private class Morning(var state: MorningState?) : MorningSource {
    val changes = ArrayList<MorningChange>()
    override suspend fun get() = state
    override suspend fun set(change: MorningChange): MorningState? {
      changes += change
      state = state?.let { s -> s.copy(on = change.on ?: s.on, at = change.at ?: s.at, notify = change.notify ?: s.notify) }
      return state
    }
  }

  @Test
  fun theMorningSummaryIsReadAndAChangeAsksForTodaysCardAgain() = runTest {
    val source = Source(DayCardResult.Missing)
    val morning = Morning(MorningState(on = true, at = "07:30", next = "2026-10-18T07:30+02:00"))
    val model = DayCardViewModel(source, DayCardSettings(), read = { text, send -> DayCardViewModel.readCard(library, text, send) }, today = { day }, now = { clock }, morningSource = morning)
    model.onShown()
    advanceUntilIdle()
    assertEquals("07:30", model.morning.value?.at)
    assertEquals(1, source.asked)
    // Moving it changes what today's card is: it is asked for again at once, and the screen shows what the server read back.
    source.today = DayCardResult.Card(card)
    assertTrue(model.changeMorning(MorningChange(at = "08:00")))
    advanceUntilIdle()
    assertEquals("08:00", model.morning.value?.at)
    assertEquals(2, source.asked)
    assertEquals(DayCardPhase.Shown, model.state.value.phase)
    // Only the notification: nothing to ask again.
    assertTrue(model.changeMorning(MorningChange(notify = false)))
    advanceUntilIdle()
    assertEquals(2, source.asked)
    // A change that does not reach the server changes nothing.
    morning.state = null
    assertFalse(model.changeMorning(MorningChange(on = false)))
    assertEquals(false, model.morning.value?.notify)
  }
}

class MorningClientTest {
  @Test
  fun theTimeMovesRoundTheClockAndOnlyWhatChangedIsSent() {
    assertEquals("07:45", shiftTime("07:30", 15))
    assertEquals("23:45", shiftTime("00:00", -15))
    assertEquals("00:10", shiftTime("23:55", 15))
    assertEquals("""{"at":"08:00"}""", MorningClient.body(MorningChange(at = "08:00")))
    assertEquals("""{"on":false,"notify":true}""", MorningClient.body(MorningChange(on = false, notify = true)))
    val state = MorningClient.state("""{"on":true,"at":"07:30","notify":true,"enabled":true,"name":"Resumen de la mañana","next":"2026-10-23T07:30+02:00","moved":false,"made_today":true,"quiet_hours":"23:00-07:00","extra":1}""")
    assertEquals(true, state?.madeToday)
    assertEquals("07:30", clockOf(state?.next))
    assertNull(clockOf(null))
  }
}
