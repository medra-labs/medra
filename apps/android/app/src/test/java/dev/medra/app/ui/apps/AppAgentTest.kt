package dev.medra.app.ui.apps

import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.Logged
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.data.Start
import dev.medra.app.data.Started
import dev.medra.app.settings.AvatarState
import dev.openui.lang.Library
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * "Ask this app": the app's own agent continues the app's conversation, its answer arrives as the log gives it, a tool
 * call that logged something makes the page read the app again, and a new conversation starts from nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppAgentTest {
  private class Server : AppAgentSource {
    val asked = mutableListOf<Triple<String, String?, Boolean>>()
    val log = mutableMapOf<String, MutableList<AssistantEvent>>()
    var next = "c1"
    var fails = false

    override suspend fun ask(app: String, message: String, conversation: String?, fresh: Boolean): Start {
      asked += Triple(message, conversation, fresh)
      if (fails) return Start.Failed
      val c = if (fresh || conversation == null) next else conversation
      val events = log.getOrPut(c) { mutableListOf() }
      val before = events.size.toLong()
      events += listOf(AssistantEvent.Message(message), AssistantEvent.Status("Usando los datos de una app"), AssistantEvent.Retry, AssistantEvent.Delta("Apuntado: "), AssistantEvent.Delta("5 km."), AssistantEvent.Done("Apuntado: 5 km."))
      return Start.Ok(Started(c, "r", before))
    }

    override fun follow(conversation: String, after: Long, keep: Boolean): Flow<Logged> =
      (log[conversation] ?: emptyList()).mapIndexed { i, e -> Logged(i + 1L, e) }.drop(after.toInt()).asFlow()
  }

  private val library = Library.parse(File("../../../packages/library/generated/library.json").readText())
  private var changes = 0

  @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())
  @After fun tearDown() = Dispatchers.resetMain()

  private fun model(server: Server) = AppAgentViewModel("correr", server, { library }, { changes++ })

  @Test
  fun theLogBecomesExchangesOneAtATime() {
    val events = listOf(
      AssistantEvent.Message("apunta que hoy corrí 5 km"),
      AssistantEvent.Status("Usando los datos de una app"),
      AssistantEvent.Delta("Voy"),
      AssistantEvent.Retry,
      AssistantEvent.Delta("Hecho"),
    )
    val working = exchangesOf(events).single()
    assertEquals("apunta que hoy corrí 5 km", working.said)
    assertEquals("Hecho", working.text)
    assertFalse(working.done)
    val done = exchangesOf(events + AssistantEvent.Done("Hecho: 5 km hoy.\n\n```openui-lang\nroot = Reply([])\n```")).single()
    assertTrue(done.done)
    assertEquals("Hecho: 5 km hoy.", done.words)
    assertEquals("root = Reply([])\n", done.code)
    assertTrue(exchangesOf(listOf(AssistantEvent.Message("x"), AssistantEvent.Failed("no"))).single().failed)
  }

  @Test
  fun anAnswerThatLoggedMakesThePageReadTheAppAgain() = runTest {
    val server = Server()
    val agent = model(server)
    agent.open(null)
    assertTrue(agent.send("apunta que hoy corrí 5 km"))
    assertTrue(agent.state.value.working)
    assertEquals("apunta que hoy corrí 5 km", agent.state.value.shown.single().said)  // the bubble is there at once
    advanceUntilIdle()
    val s = agent.state.value
    assertNull(s.pending)
    assertFalse(s.working)
    assertEquals("Apuntado: 5 km.", s.exchanges.single().words)
    assertEquals("c1", s.conversation)
    assertTrue(changes >= 1)
    assertEquals(AvatarState.Idle, avatarStateOf(s))
  }

  @Test
  fun theAppsLatestConversationGoesOnUntilANewOneStarts() = runTest {
    val server = Server()
    server.log["old"] = mutableListOf(AssistantEvent.Message("¿cómo voy?"), AssistantEvent.Done("Llevas 12 km este mes."))
    val agent = model(server)
    agent.open("old")
    advanceUntilIdle()
    assertEquals(listOf("¿cómo voy?"), agent.state.value.exchanges.map { it.said })
    assertEquals(0, changes)  // reading what was said before changes nothing
    agent.send("apunta 5 km")
    advanceUntilIdle()
    assertEquals(Triple("apunta 5 km", "old", false), server.asked.last())
    assertEquals(2, agent.state.value.exchanges.size)
    agent.startOver()
    assertTrue(agent.state.value.shown.isEmpty())
    server.next = "c2"
    agent.send("hola")
    advanceUntilIdle()
    assertEquals(Triple("hola", null, true), server.asked.last())
    assertEquals("c2", agent.state.value.conversation)
    assertEquals(listOf("hola"), agent.state.value.exchanges.map { it.said })
  }

  @Test
  fun aMessageThatCouldNotBeSentSaysSoAndOneAtATime() = runTest {
    val server = Server().apply { fails = true }
    val agent = model(server)
    assertFalse(agent.send("  "))
    agent.send("hola")
    assertFalse(agent.send("otra"))  // one at a time
    advanceUntilIdle()
    assertTrue(agent.state.value.failed)
    assertFalse(agent.state.value.working)
    assertEquals(AvatarState.Blocked, avatarStateOf(agent.state.value))
  }

  @Test
  fun theAppSaysWhatAgentsMayDoAndWhetherItHasItsOwn() {
    val row = """{"id": "correr", "name": "Correr", "icon": "footprints", "template": "tracker", "template_name": "Tracker", "note": "", "store": "correr-1a2b3c", "created": "2026-10-19", "program": "root = Reply([])", "data": {"entries": [], "summary": {}}"""
    val on = MedraAppsClient.detail("$row, \"agent_access\": \"deny\", \"agent\": {\"on\": true, \"conversation\": \"c9\"}}")
    assertEquals("deny", on.agentAccess)
    assertTrue(on.agentOn)
    assertEquals("c9", on.agentConversation)
    val older = MedraAppsClient.detail("$row}")
    assertEquals("ask", older.agentAccess)  // a server from before says nothing: agents ask
    assertFalse(older.agentOn)
  }

  @Test
  fun anAppKeepsItsIdentityWhenItsNoteMovesIntoAStore() {
    val before = MedraAppsClient.app(kotlinx.serialization.json.Json.parseToJsonElement("""{"id": "agua", "template": "hydration", "note": "App - Agua 3", "created": "2026-10-19"}""").let { it as kotlinx.serialization.json.JsonObject })
    val after = MedraAppsClient.app(kotlinx.serialization.json.Json.parseToJsonElement("""{"id": "agua", "template": "hydration", "note": "App - Agua 3", "store": "agua-9f8e7d", "created": "2026-10-19"}""").let { it as kotlinx.serialization.json.JsonObject })
    assertEquals(before.incarnation, after.incarnation)
    val fresh1 = MedraAppsClient.app(kotlinx.serialization.json.Json.parseToJsonElement("""{"id": "agua", "template": "hydration", "store": "agua-111111", "created": "2026-10-20"}""").let { it as kotlinx.serialization.json.JsonObject })
    val fresh2 = fresh1.copy(store = "agua-222222")
    assertTrue(fresh1.incarnation != fresh2.incarnation)  // made again the same day under the same id: another app
  }
}
