package dev.medra.app.ui.chat

import dev.medra.app.data.AppOffer
import dev.medra.app.data.MedraApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StepsTest {
  @Test
  fun anAppBeingMadeShowsItsLastStepsAndTheOneItIsOn() {
    var steps = stepsAfterStatus(emptyList(), "Haciendo una app")
    steps = stepsAfterRoleStart(steps, "planner", null, "Haciendo una app")
    // Before a role says anything there is nothing to show yet.
    assertEquals(null, makingStep(steps))
    listOf("Escribiendo el plan", "Empezando la app", "Escribiendo la pantalla y sus partes", "Comprobándola y mirando cómo se ve", "Retocando la app", "Comprobándola y mirando cómo se ve")
      .forEach { steps = stepsAfterRunStatus(steps, "planner", it) }
    val making = makingStep(steps)!!
    val (before, shown) = buildProgress(making.children, recent = 2, all = false)
    // The repeated look is a step of its own: a new line after another finishes the one before.
    assertEquals(3, before)
    assertEquals(listOf("Comprobándola y mirando cómo se ve", "Retocando la app", "Comprobándola y mirando cómo se ve"), shown.map { it.label })
    assertEquals(listOf(StepState.Done, StepState.Done, StepState.Working), shown.map { it.state })
    // Asked to see each step, every one shows.
    assertEquals(0 to making.children, buildProgress(making.children, recent = 2, all = true))
    // Once the call is over, nothing is being made.
    assertEquals(null, makingStep(stepsSettled(steps)))
  }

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
  fun aSubAgentsStepsGoUnderTheStepThatHandedTheWorkOver() {
    var steps = stepsAfterStatus(emptyList(), "Haciendo una app")
    steps = stepsAfterNested(steps, "Empezando la app")
    steps = stepsAfterNested(steps, "Comprobando la app")
    assertEquals(1, steps.size)
    assertEquals(StepState.Working, steps[0].state)
    assertEquals(listOf(ChatStep("Empezando la app", StepState.Done), ChatStep("Comprobando la app", StepState.Working)), steps[0].children)
    // The calling agent's next step closes the call and everything under it.
    steps = stepsAfterStatus(steps, "Escribiendo")
    assertEquals(listOf(StepState.Done, StepState.Done), steps[0].children.map { it.state })
    // A nested line with nothing running starts its own step.
    assertEquals(listOf("x"), stepsAfterNested(stepsSettled(steps), "x").drop(2).map { it.label })
  }

  @Test
  fun aNestedStatusFromTheLogIsReadAsNested() {
    val event = dev.medra.app.data.AssistantClient.event("""data: {"seq": 4, "type": "status", "text": "Mirando la app", "run": "r2", "parent": "r1"}""")
    assertEquals(dev.medra.app.data.AssistantEvent.Status("Mirando la app", nested = true, run = "r2"), event)
    val plain = dev.medra.app.data.AssistantClient.event("""data: {"seq": 3, "type": "status", "text": "Haciendo una app", "run": "r1"}""")
    assertEquals(dev.medra.app.data.AssistantEvent.Status("Haciendo una app"), plain)
  }

  @Test
  fun theCompartmentHoldsOnlyFinishedSteps() {
    val steps = stepsAfterStatus(stepsAfterStatus(emptyList(), "a"), "b")
    assertEquals(listOf("a"), finishedSteps(steps).map { it.label })
  }

  @Test
  fun detailsKeepTheirNamesAndAPlainLineIsADetailOfItsOwn() {
    // The server words a card's detail as plain lines (services/src/medra/harness/loop.py question_for): a named one
    // ("Plantilla: Agua") shows its name above its value, and any other line is shown as it is.
    val details = detailsOf("Plantilla: Agua\nUna pantalla hecha para ti\nMeta al día: — → 10 vasos\nempty: ")
    assertEquals(listOf(Detail("Plantilla", "Agua"), Detail("", "Una pantalla hecha para ti"), Detail("", "Meta al día: — → 10 vasos")), details)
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
