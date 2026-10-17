package dev.medra.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentsClientTest {
  @Test
  fun theListIsRead() {
    val text =
      """[
        {"id":"general","name":"Medra","icon":"sparkles","role":"Everything","hired":true,"core":true,"state":"active","ends":null},
        {"id":"planner","name":"Planner","icon":"calendar-clock","role":"Plans your days","hired":true,"core":false,"state":"paused","ends":"2026-10-31"},
        {"id":"study","name":"Study","icon":"graduation-cap","role":"Helps you study","hired":false,"core":false,"state":"active","ends":null}
      ]"""
    val agents = AgentsClient.agents(text)
    assertEquals(listOf("general", "planner", "study"), agents.map { it.id })
    assertTrue(agents[0].core)
    assertFalse(agents[0].paused)
    assertEquals(Agent("planner", "Planner", "calendar-clock", "Plans your days", hired = true, core = false, paused = true, ends = "2026-10-31"), agents[1])
    assertFalse(agents[2].hired)
  }

  @Test
  fun oneAgentHasNoHiredOrCoreAndCountsAsTheirs() {
    val agent = AgentsClient.agent("""{"id":"study","name":"Study","icon":"graduation-cap","role":"Helps you study","state":"active","ends":"2026-11-01"}""")
    assertTrue(agent.hired)
    assertFalse(agent.core)
    assertEquals("2026-11-01", agent.ends)
  }

  @Test
  fun missingOptionalFieldsFallBack() {
    val agent = AgentsClient.agent("""{"id":"x","name":"X"}""")
    assertEquals("bot", agent.icon)
    assertEquals("", agent.role)
    assertFalse(agent.paused)
  }
}
