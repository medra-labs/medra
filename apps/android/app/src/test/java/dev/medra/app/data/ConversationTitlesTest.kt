package dev.medra.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** How a conversation is named on every screen, and how the server's titles come into the kept conversations. */
class ConversationTitlesTest {
  @get:Rule val folder = TemporaryFolder()

  private fun conversation(id: String, title: String = "hola qué tal estás hoy por la tarde", by: String = "") =
    Conversation(id, title, 1, "Medra", "sparkles", listOf(StoredTurn("hola qué tal estás hoy por la tarde", "Bien.")), titleBy = by)

  @Test
  fun everyKindOfTitleOverTheTable() {
    // title from the server, first message, words -> what shows
    val table = listOf(
      Triple(null, "hola qué tal", 6) to "hola qué tal",
      Triple(null, "uno dos tres cuatro cinco seis siete", 6) to "uno dos tres cuatro cinco seis…",
      Triple("Saludo", "hola qué tal", 6) to "Saludo",
      Triple("  ", "hola", 6) to "hola",
      Triple(null, "   ", 6) to null,
      Triple(null, null, 6) to null,
      Triple("Mis entrenos", null, 6) to "Mis entrenos",
    )
    for ((input, expected) in table) assertEquals(input.toString(), expected, titleFor(input.first, input.second, input.third))
  }

  @Test
  fun aKeptConversationShowsItsServerTitleOnlyOnceTheServerNamedIt() {
    assertEquals("hola qué tal estás hoy por…", conversation("a").shownTitle(6))
    assertEquals("Saludo", conversation("a", "Saludo", "model").shownTitle(6))
    assertEquals("Mi charla", conversation("a", "Mi charla", "person").shownTitle(6))
  }

  @Test
  fun theServersTitlesComeIntoTheKeptConversations() {
    val store = ConversationStore(folder.root)
    store.save(conversation("a"))
    store.save(conversation("b", "Mi charla", "person"))
    store.save(conversation("c"))
    val server = listOf(ServerTitle("a", "Saludo", "model"), ServerTitle("b", "Mi charla", "person"), ServerTitle("z", "Otra", "model"))
    assertEquals(listOf("a"), titlesChanged(store.all(), server).map { it.id })
    assertTrue(store.retitle(server))
    assertEquals("Saludo" to "model", store.load("a")!!.let { it.title to it.titleBy })
    // Its turns are kept: only the title changed.
    assertEquals(conversation("a").turns, store.load("a")!!.turns)
    assertEquals("", store.load("c")!!.titleBy)
    assertFalse(store.retitle(server))
  }

  @Test
  fun aTitleEventIsReadFromTheLog() {
    val event = AssistantClient.event("""data: {"seq": 4, "type": "title", "text": "{\"title\": \"Plan semanal\", \"by\": \"model\"}", "run": null}""")
    assertEquals(AssistantEvent.Title("Plan semanal", "model"), event)
    assertNull(AssistantClient.event("""data: {"seq": 4, "type": "title", "text": "{}", "run": null}"""))
  }
}
