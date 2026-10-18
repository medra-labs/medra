package dev.medra.app.ui.chat

import dev.medra.app.data.AppOffer
import dev.medra.app.data.MedraApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StepsTest {
  @Test
  fun aNewStatusFinishesTheStepBefore() {
    val steps = stepsAfterStatus(stepsAfterStatus(emptyList(), "Reading notes"), "Looking at the weather")
    assertEquals(listOf(ChatStep("Reading notes", StepState.Done), ChatStep("Looking at the weather", StepState.Working)), steps)
  }

  @Test
  fun aRepeatedStatusChangesNothing() {
    val once = stepsAfterStatus(emptyList(), "Reading notes")
    assertEquals(once, stepsAfterStatus(once, "Reading notes"))
    assertEquals(once, stepsAfterStatus(once, "  "))
  }

  @Test
  fun settlingFinishesTheRunningStepOrFailsIt() {
    val steps = stepsAfterStatus(stepsAfterStatus(emptyList(), "a"), "b")
    assertEquals(listOf(StepState.Done, StepState.Done), stepsSettled(steps).map { it.state })
    assertEquals(listOf(StepState.Done, StepState.Error), stepsSettled(steps, failed = true).map { it.state })
  }

  @Test
  fun theCompartmentHoldsOnlyFinishedSteps() {
    val steps = stepsAfterStatus(stepsAfterStatus(emptyList(), "a"), "b")
    assertEquals(listOf("a"), finishedSteps(steps).map { it.label })
  }

  @Test
  fun detailsKeepTheirKeysAndJoinContinuationLines() {
    val details = detailsOf("file_name: plan.md\nbody: first line\nsecond line\nempty: ")
    assertEquals(listOf(Detail("file name", "plan.md"), Detail("body", "first line\nsecond line")), details)
  }

  @Test
  fun anOfferTurnedDownStaysDownAndAMadeOneCannotBeDeclined() {
    val offers = listOf(ChatOffer("a", "Habit", listOf("notes"), listOf("reminders")), ChatOffer("b", "App"))
    val after = offersAfter(offersAfter(offers, "a", make = false), "a", make = true)
    assertEquals(OfferState.Declined, after[0].state)
    assertEquals(OfferState.Offered, after[1].state)
    assertEquals(OfferState.Made, offersAfter(offers, "b", make = true)[1].state)
  }

  @Test
  fun anAppOfferIsShownOnceAndSettlesIntoTheAppItBecame() {
    val offer = chatOffer(AppOffer("offer-tracker-agua", "Tracker: Agua", "Agua", listOf("Its own note"), listOf("Stays here"), listOf("Your average"), "tracker", why = "You count it."))
    val twice = offersWith(offersWith(emptyList(), offer), offer)
    assertEquals(1, twice.size)
    assertEquals("You count it.", twice[0].why)
    val making = offersMaking(twice, offer.id)
    assertTrue(making[0].making)
    val failed = offersMade(making, offer.id, made = null)
    assertEquals(OfferState.Offered, failed[0].state)
    assertTrue(failed[0].failed)
    val app = MedraApp("agua-1", "Agua", "notebook-text", "tracker", "Tracker")
    val made = offersMade(offersMaking(failed, offer.id), offer.id, made = app)
    assertEquals(OfferState.Made, made[0].state)
    assertEquals(app, made[0].made)
    assertFalse(made[0].making || made[0].failed)
  }

  @Test
  fun theAppsMadeInATurnAreTheOnesThatWereNotThereBefore() {
    val a = MedraApp("a", "A", "x", "tracker", "Tracker")
    val b = MedraApp("b", "B", "x", "counter", "Habit")
    assertEquals(listOf(b), newApps(setOf("a"), listOf(a, b)))
    assertEquals(emptyList<MedraApp>(), newApps(setOf("a"), null))
  }

  @Test
  fun auroraFollowsTheWorkAndTheSettings() {
    val on = ChatSettings(auroraIntensity = 0.8f)
    assertEquals(0.8f, auroraLevel(AuroraActivity.Thinking, on), 0.001f)
    assertEquals(0.6f, auroraLevel(AuroraActivity.Answering, on), 0.001f)
    assertEquals(0f, auroraLevel(AuroraActivity.Rest, on), 0.001f)
    assertEquals(0.4f, auroraLevel(AuroraActivity.Rest, on.copy(auroraAtRest = 0.5f)), 0.001f)
    assertEquals(0f, auroraLevel(AuroraActivity.Thinking, on.copy(aurora = false)), 0.001f)
    assertEquals(0f, auroraPace(AuroraActivity.Rest), 0f)
    assertTrue(auroraPace(AuroraActivity.Answering) < auroraPace(AuroraActivity.Thinking))
  }

  @Test
  fun auroraThinksUntilWordsArrive() {
    assertEquals(AuroraActivity.Rest, auroraActivity(listOf(ChatTurn("hi", working = false))))
    assertEquals(AuroraActivity.Thinking, auroraActivity(listOf(ChatTurn("hi"))))
    assertEquals(AuroraActivity.Answering, auroraActivity(listOf(ChatTurn("hi", before = "Well", text = "Well"))))
  }
}
