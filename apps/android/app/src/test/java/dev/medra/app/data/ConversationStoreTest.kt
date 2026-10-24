package dev.medra.app.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConversationStoreTest {
  @get:Rule val folder = TemporaryFolder()

  private fun conversation(id: String, updated: Long) = Conversation(id, "Gloves", updated, "Medra", "sparkles", listOf(StoredTurn("hi", "Hola")))

  @Test
  fun aDeletedConversationOwesItsMemoryUntilTheServerForgetsIt() = kotlinx.coroutines.test.runTest {
    val store = ConversationStore(folder.root)
    store.save(conversation("a", 1))
    store.save(conversation("b", 2))
    store.delete("a")
    store.delete("b")
    assertEquals(setOf("a", "b"), store.memoryOwed())
    // The server is not reached for "b": it stays owed and is asked again next time; "a" is done.
    val asked = mutableListOf<String>()
    assertEquals(listOf("a"), forgetDeletedMemory(store) { id -> asked += id; id == "a" })
    assertEquals(setOf("b"), store.memoryOwed())
    assertEquals(listOf("b"), forgetDeletedMemory(store) { id -> asked += id; true })
    assertEquals(emptySet<String>(), store.memoryOwed())
    assertEquals(listOf("a", "b", "b"), asked)
    // A failure that throws is the same as not reached; the conversation stays deleted either way.
    store.delete("c")
    assertEquals(emptyList<String>(), forgetDeletedMemory(store) { error("offline") })
    assertEquals(setOf("c"), store.memoryOwed())
    assertEquals(setOf("a", "b", "c"), store.deleted())
  }

  @Test
  fun aConversationComesBackAsItWasSaved() {
    val store = ConversationStore(folder.root)
    store.save(conversation("a", 1))
    assertEquals(conversation("a", 1), store.load("a"))
    assertNull(store.load("missing"))
  }

  @Test
  fun theNewestComesFirstAndABrokenFileDoesNotHideTheRest() {
    val store = ConversationStore(folder.root)
    store.save(conversation("old", 1))
    store.save(conversation("new", 2))
    File(folder.root, "broken.json").writeText("not json")
    assertEquals(listOf("new", "old"), store.all().map { it.id })
  }

  @Test
  fun aFileWithoutAnAgentIdBelongsToTheGeneralAgent() {
    File(folder.root, "old.json").writeText("""{"id":"old","title":"t","updated":1,"agent":"Medra","icon":"sparkles","turns":[]}""")
    assertEquals("general", ConversationStore(folder.root).load("old")?.agentId)
  }

  @Test
  fun theAgentIdIsKept() {
    val store = ConversationStore(folder.root)
    store.save(conversation("a", 1).copy(agentId = "planner"))
    assertEquals("planner", store.load("a")?.agentId)
  }

  @Test
  fun aConversationCanBeDeleted() {
    val store = ConversationStore(folder.root)
    store.save(conversation("a", 1))
    store.delete("a")
    assertEquals(emptyList<Conversation>(), store.all())
  }

  @Test
  fun theListHasEveryConversationTheServerKeepsNotOnlyThoseStartedHere() {
    // A new phone, or the app reinstalled: nothing kept here, four on the server, one of them a routine's.
    val store = ConversationStore(folder.root)
    store.save(conversation("here", 50))
    val server = listOf(
      ServerConversation("routine", "Resumen de la mañana", "model", 90, agent = "planner"),
      ServerConversation("here", "Guantes de invierno", "model", 60, agent = "general"),
      ServerConversation("other-phone", null, "", 40),
      ServerConversation("in-app", "Correr", "app", 30, agent = "general", app = "correr"),
    )
    val listed = store.listed(server)
    assertEquals(listOf("routine", "here", "other-phone", "in-app"), listed.map { it.id })
    // One kept here stays as kept, with the server's title and time.
    val here = listed[1]
    assertEquals(listOf(StoredTurn("hi", "Hola")), here.turns)
    assertEquals("Guantes de invierno" to "model", here.title to here.titleBy)
    assertEquals(60L, here.updated)
    // One only the server has keeps its agent, its app and its title, and is drawn from the server's log when it opens.
    val routine = listed[0]
    assertEquals(Triple("planner", "Resumen de la mañana", "model"), Triple(routine.agentId, routine.title, routine.titleBy))
    assertEquals(emptyList<StoredTurn>(), routine.turns)
    assertEquals("general", listed[2].agentId)
    assertEquals("" to "", listed[2].title to listed[2].titleBy)
    assertEquals("correr", listed[3].app)
    // Without the server, what is kept here.
    assertEquals(listOf("here"), store.listed(null).map { it.id })
  }

  @Test
  fun aConversationDeletedHereDoesNotComeBackFromTheServer() {
    val store = ConversationStore(folder.root)
    store.save(conversation("a", 1))
    store.delete("a")
    store.delete("b")
    val server = listOf(ServerConversation("a", "A", "model", 5), ServerConversation("b", "B", "model", 4), ServerConversation("c", "C", "model", 3))
    assertEquals(listOf("c"), store.listed(server).map { it.id })
  }
}
