package dev.medra.app.ui.chat

import dev.medra.app.data.Conversation
import dev.medra.app.data.StoredTurn
import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationSearchTest {
  private val week = Conversation(
    "c1", "Organizar la semana", 0, "Planner", "calendar-clock",
    listOf(StoredTurn("deja las tardes libres", "Hecho: el gimnasio queda a las 19:00.")), agentId = "planner", appName = "Agua",
  )

  @Test
  fun `a search finds a conversation by any word in its title, app, agent or what was said, ignoring case and accents`() {
    val cases = listOf(
      "" to true,
      "   " to true,
      "semana" to true,
      "SEMANA" to true,
      "tardes" to true,
      "gimnasio" to true,
      "planner" to true,
      "agua" to true,
      "organizar gimnasio" to true,
      "organízar" to true,
      "organizar boxeo" to false,
      "boxeo" to false,
    )
    for ((query, found) in cases) assertEquals("“$query”", found, matches(week, query))
  }
}
