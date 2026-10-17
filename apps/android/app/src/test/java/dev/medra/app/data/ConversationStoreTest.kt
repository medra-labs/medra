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
}
