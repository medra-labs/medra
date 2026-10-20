package dev.medra.app.ui.agents

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.R
import dev.medra.app.data.Agent
import dev.medra.app.data.Connector
import dev.medra.app.data.ConnectorSecret
import dev.medra.app.data.ConnectorTool
import dev.medra.app.data.ConnectorsClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A stand-in for the server's connectors: it keeps what it was told and answers with the connector as it holds it. */
private class FakeConnectors(vararg start: Connector) : ConnectorsApi {
  val held = start.associateBy { it.name }.toMutableMap()
  var refuse = false
  val changes = ArrayList<Triple<String, Boolean?, List<String>?>>()

  override suspend fun list() = held.values.toList()

  override suspend fun change(name: String, enabled: Boolean?, agents: List<String>?): Connector? {
    changes += Triple(name, enabled, agents)
    if (refuse) return null
    val now = held.getValue(name)
    val next = now.copy(enabled = enabled ?: now.enabled, agents = agents ?: now.agents, state = if (enabled == false) "off" else if (enabled == true) "connecting" else now.state)
    held[name] = next
    return next
  }

  override suspend fun reconnect(name: String) = held.getValue(name).copy(state = "connecting").also { held[name] = it }

  override suspend fun agents() = listOf(Agent("general", "Medra", "sparkles", ""), Agent("planner", "Planner", "calendar", ""), Agent("study", "Study", "book", "", hired = false))
}

private val calendar =
  Connector(
    name = "calendar",
    title = "Google Calendar",
    kind = "google_calendar",
    state = "connected",
    agents = listOf("general"),
    tools = listOf(ConnectorTool("list-events", "List events", "read"), ConnectorTool("create-event", "Create event", "write")),
  )
private val home = Connector(name = "home", title = "Home Assistant", kind = "home_assistant", transport = "http", state = "failed", error = "MEDRA_HA_TOKEN is not set on the server", secrets = listOf(ConnectorSecret("MEDRA_HA_TOKEN", false)))

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionsViewModelTest {
  @org.junit.Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @org.junit.After fun tearDown() = Dispatchers.resetMain()

  @Test
  fun `the screen shows what the server answered, and only the person's own agents can be given a connector`() = runTest {
    val server = FakeConnectors(calendar, home)
    val vm = ConnectionsViewModel(api = server)
    advanceUntilIdle()
    assertEquals(listOf("calendar", "home"), vm.state.value.connectors!!.map { it.name })
    assertEquals(listOf("general", "planner"), vm.state.value.agents.map { it.id })

    assertTrue(vm.setAgent("calendar", "planner", true).await())
    assertEquals(listOf("general", "planner"), vm.state.value.connectors!!.first().agents)
    assertTrue(vm.setAgent("calendar", "general", false).await())
    assertEquals(listOf("planner"), vm.state.value.connectors!!.first().agents)

    assertTrue(vm.setEnabled("calendar", false).await())
    assertFalse(vm.state.value.connectors!!.first().enabled)
    assertEquals("off", vm.state.value.connectors!!.first().state)
  }

  @Test
  fun `a change the server does not take leaves the screen as it was and says so`() = runTest {
    val server = FakeConnectors(calendar).apply { refuse = true }
    val vm = ConnectionsViewModel(api = server)
    advanceUntilIdle()
    assertFalse(vm.setEnabled("calendar", false).await())
    assertTrue(vm.state.value.connectors!!.single().enabled)
    assertTrue(vm.state.value.failed)
  }

  @Test
  fun `opened from an agent, the connectors it was given come first, and a starting one is read again`() = runTest {
    val vm = ConnectionsViewModel("general", FakeConnectors(home, calendar))
    advanceUntilIdle()
    assertEquals(listOf("calendar", "home"), vm.state.value.connectors!!.map { it.name })
    assertFalse(vm.settling)
    vm.reconnect("home").await()
    assertTrue(vm.settling)
  }

  @Test
  fun `the server's listing is read as it comes, with no secret in it`() {
    val text = """[{"name":"home","title":"Home Assistant","kind":"home_assistant","transport":"http","enabled":true,"state":"failed",
      "error":"MEDRA_HA_TOKEN is not set on the server","since":"2026-10-19T20:00:00+00:00","agents":["general"],"tools":[],
      "secrets":[{"name":"MEDRA_HA_TOKEN","set":false}],"later":1}]"""
    val read = ConnectorsClient.connectors(text).single()
    assertEquals(listOf("MEDRA_HA_TOKEN"), read.missing)
    assertTrue(read.failed)
    assertEquals("""{"enabled":false,"agents":["general"]}""", ConnectorsClient.changeBody(false, listOf("general")))
  }

  @Test
  fun `every kind has a guide, and an unknown kind gets the general one`() {
    assertEquals(R.string.connector_how_google_calendar, howTo("google_calendar"))
    assertEquals(R.string.connector_how_home_assistant, howTo("home_assistant"))
    assertEquals(R.string.connector_how_other, howTo("other"))
    assertEquals(R.string.connector_how_other, howTo("school_portal"))
  }
}

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class ConnectionsScreenUiTest {
  @get:Rule val rule = createComposeRule()

  @Test
  fun `a connector shows its state, opens in place with its tools and agents, and turns off with its switch`() {
    val server = FakeConnectors(calendar, home)
    rule.setContent { MaterialTheme { ConnectionsScreen(agentId = null, onBack = {}, api = server) } }
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("Google Calendar")).fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithText("Connected · 2 tools").assertExists()
    rule.onNodeWithText("Not connecting").assertExists()
    rule.onNodeWithText("Missing on the server: MEDRA_HA_TOKEN").assertExists()

    rule.onNodeWithText("Google Calendar").performClick()
    rule.onNodeWithText("Create event").performScrollTo().assertExists()
    rule.onNodeWithText("Asks first").assertExists()
    rule.onNodeWithText("Planner").performScrollTo().performClick()
    rule.waitUntil(3_000) { server.changes.isNotEmpty() }
    assertEquals(Triple("calendar", null, listOf("general", "planner")), server.changes.last())

    rule.onNodeWithTag("connector-switch-calendar").performScrollTo().assertIsOn().performClick()
    rule.waitUntil(3_000) { server.changes.size == 2 }
    rule.onNodeWithTag("connector-switch-calendar").assertIsOff()
    assertEquals(Triple("calendar", false, null), server.changes.last())
  }

  @Test
  fun `opened from an agent, the switch gives that agent the connector and the failure is said once`() {
    val server = FakeConnectors(calendar, home)
    // The agent's avatar breathes forever; with less motion it stands still, so the test can wait for the screen to settle.
    rule.setContent {
      androidx.compose.runtime.CompositionLocalProvider(dev.medra.app.ui.motion.LocalMotion provides dev.medra.app.settings.MotionSettings().reducedIf(true)) {
        MaterialTheme { ConnectionsScreen(agentId = "planner", onBack = {}, api = server) }
      }
    }
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("Turn a connection on for Planner and it can use its tools. A tool that changes something still asks first.")).fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithText("Can use it: Medra").assertExists()
    // A secret the server lacks is the one reason shown, not the server's own words beside it.
    rule.onNodeWithText("Missing on the server: MEDRA_HA_TOKEN").assertExists()
    assertEquals(0, rule.onAllNodes(androidx.compose.ui.test.hasText("MEDRA_HA_TOKEN is not set on the server")).fetchSemanticsNodes().size)
    rule.onNodeWithTag("connector-switch-calendar").assertIsOff().performClick()
    rule.waitUntil(3_000) { server.changes.isNotEmpty() }
    assertEquals(Triple("calendar", null, listOf("general", "planner")), server.changes.single())
    rule.onNodeWithTag("connector-switch-calendar").assertIsOn()
  }

  @Test
  fun `with no connectors the screen says where they are set up`() {
    rule.setContent { MaterialTheme { ConnectionsScreen(agentId = null, onBack = {}, api = FakeConnectors()) } }
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("No connections yet")).fetchSemanticsNodes().isNotEmpty() }
  }
}
