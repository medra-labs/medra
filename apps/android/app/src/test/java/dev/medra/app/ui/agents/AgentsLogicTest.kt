package dev.medra.app.ui.agents

import dev.medra.app.data.Agent
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.Offer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentsLogicTest {
  private val hired = Agent("planner", "Planner", "calendar-clock", "Plans", ends = "2026-10-31", autonomy = "ask", defaultDays = 14)

  @Test
  fun anOfferSaysWhatItReadsWritesWhereItRunsAndWhatItKeeps() {
    val facts = offerFacts(Offer(reads = listOf("notes", "weather"), writes = listOf("notes"), runs = listOf("backend"), keeps = "stays"))
    assertEquals(
      listOf(
        Fact(FactKind.Reads, "notes", "file-text"),
        Fact(FactKind.Reads, "weather", "cloud-sun"),
        Fact(FactKind.Writes, "notes", "pencil"),
        Fact(FactKind.Runs, "backend", "monitor"),
        Fact(FactKind.Keeps, "stays", "lock"),
      ),
      facts,
    )
  }

  @Test
  fun anAgentThatReachesOutSaysSoAndAnUnknownSourceStillShows() {
    val facts = offerFacts(Offer(reads = listOf("calendar"), keeps = "reaches_out"))
    assertEquals("eye", facts.first().icon)
    assertEquals(Fact(FactKind.Keeps, "reaches_out", "globe"), facts.last())
  }

  @Test
  fun aHiredAgentShowsItsTermAndHowItActs() {
    assertEquals(listOf(FactKind.Term, FactKind.Autonomy), termFacts(hired).map { it.kind })
    assertEquals("open", termFacts(hired.copy(ends = null)).first().key)
    assertEquals("zap", termFacts(hired.copy(autonomy = "act")).last().icon)
    assertTrue(termFacts(hired.copy(core = true)).isEmpty())
  }

  @Test
  fun aTermWithAnEndKeepsItOrRunsOpenAndOneWithoutStartsAgainForTheDefaultDays() {
    assertEquals(listOf("until" to true, "open" to false), termOptions(hired).map { it.key to it.selected })
    val open = termOptions(hired.copy(ends = null))
    assertEquals(listOf("open" to true, "days" to false), open.map { it.key to it.selected })
    assertEquals(14, open.last().days)
    assertEquals(listOf("open"), termOptions(hired.copy(ends = null, defaultDays = null)).map { it.key })
  }

  @Test
  fun choosingTheTermAlreadyThereChangesNothing() {
    assertFalse(termChange(termOptions(hired).first()))
    assertTrue(termChange(termOptions(hired).last()))
  }

  @Test
  fun offersLeaveWhenHiredOrPutAway() {
    val agents = listOf(hired, Agent("study", "Study", "graduation-cap", "", hired = false), Agent("x", "X", "bot", "", hired = false))
    assertEquals(listOf("study", "x"), offersOf(agents, emptySet()).map { it.id })
    assertEquals(listOf("x"), offersOf(agents, setOf("study")).map { it.id })
    assertTrue(offersOf(null, emptySet()).isEmpty())
  }

  @Test
  fun theBackendsFieldsAreRead() {
    val agents = AgentsClient.agents(
      """[{"id":"planner","name":"Planner","icon":"calendar-clock","role":"Plans","hired":true,"core":false,"state":"active","ends":null,"autonomy":"act","working":true,"said":"Monday is laid out.","default_days":14},
          {"id":"study","name":"Study","icon":"graduation-cap","role":"Helps","hired":false,"core":false,"state":"active","ends":null,"autonomy":null,"working":false,"said":null,"default_days":14,
           "offer":{"reads":["notes"],"writes":["notes"],"runs":["backend"],"keeps":"stays"}}]""",
    )
    assertEquals("act", agents[0].autonomy)
    assertTrue(agents[0].working)
    assertEquals("Monday is laid out.", agents[0].said)
    assertEquals(14, agents[0].defaultDays)
    assertEquals(Offer(listOf("notes"), listOf("notes"), listOf("backend"), "stays"), agents[1].offer)
  }

  @Test
  fun theTermsBodyLeavesOutWhatDoesNotChange() {
    assertEquals("""{"autonomy":"act"}""", AgentsClient.termsBody("act", null, false))
    assertEquals("""{"days":null}""", AgentsClient.termsBody(null, null, true))
    assertEquals("""{"days":14}""", AgentsClient.termsBody(null, 14, true))
  }
}
