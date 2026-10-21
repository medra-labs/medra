package dev.medra.app.ui.agents

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.R
import dev.medra.app.data.Agent
import dev.medra.app.data.CatalogEntry
import dev.medra.app.data.ChatCard
import dev.medra.app.data.ChatCards
import dev.medra.app.data.Connector
import dev.medra.app.data.ConnectorAnswer
import dev.medra.app.data.SignInAnswer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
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

  var entries = listOf(
    CatalogEntry("notion", "Notion", url = "https://mcp.notion.com/mcp", about = mapOf("en" to "Your pages.", "es" to "Tus páginas.")),
    CatalogEntry("localcal", "Local calendar", transport = "stdio", command = "npx -y some-calendar-mcp@1.0.0"),
  )
  val added = ArrayList<List<String?>>()
  val chosen = ArrayList<Triple<String, String, String?>>()
  var signIn: SignInAnswer = SignInAnswer.Connected(null)
  val signIns = ArrayList<String>()

  override suspend fun catalog() = entries

  override suspend fun add(catalog: String?, url: String?, title: String?, command: String?): ConnectorAnswer {
    added += listOf(catalog, url, title, command)
    if (refuse) return ConnectorAnswer.Refused("the command was not confirmed as it is")
    val made = Connector(name = catalog ?: "mine", title = entries.firstOrNull { it.id == catalog }?.title ?: title ?: "Mine", transport = "http", state = "connecting", added = true, catalog = catalog)
    held[made.name] = made
    return ConnectorAnswer.Done(made)
  }

  override suspend fun choose(name: String, tool: String, choice: String?): Connector? {
    chosen += Triple(name, tool, choice)
    val now = held.getValue(name)
    return now.copy(tools = now.tools.map { if (it.name == tool) it.copy(choice = choice ?: it.choice, chosen = choice != null, new = false) else it }).also { held[name] = it }
  }

  override suspend fun signIn(name: String): SignInAnswer {
    signIns += name
    return signIn
  }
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
private val notion = Connector(name = "notion", title = "Notion", transport = "http", state = "needs_sign_in", signsIn = true, added = true, catalog = "notion")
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
  fun `a sign-in out in the browser keeps the screen reading until the connector connects`() = runTest {
    val server = FakeConnectors(notion).apply { signIn = SignInAnswer.Open("https://mcp.notion.com/authorize?state=x") }
    val vm = ConnectionsViewModel(api = server)
    advanceUntilIdle()
    assertTrue(vm.signIn("notion") is SignInAnswer.Open)
    assertEquals("notion", vm.state.value.signingIn)
    assertTrue(vm.settling)
    server.held["notion"] = notion.copy(state = "connected", signedIn = true)
    vm.load()
    advanceUntilIdle()
    assertEquals(null, vm.state.value.signingIn)
    assertTrue(vm.state.value.connectors!!.single().connected)
  }

  @Test
  fun `a sign-in the server refuses says why on that card`() = runTest {
    val server = FakeConnectors(notion).apply { signIn = SignInAnswer.Refused("the server needs an HTTPS address (public_url) for sign-in") }
    val vm = ConnectionsViewModel(api = server)
    advanceUntilIdle()
    vm.signIn("notion")
    assertEquals("notion" to "the server needs an HTTPS address (public_url) for sign-in", vm.state.value.signInError)
  }

  @Test
  fun `adding from the catalog shows the connector as the server holds it, open, and the entry as added`() = runTest {
    val server = FakeConnectors(calendar)
    val vm = ConnectionsViewModel(api = server, addEntry = "notion")
    advanceUntilIdle()
    assertTrue(vm.state.value.adding)
    assertEquals("notion", vm.state.value.addOpen)
    assertTrue(vm.add(catalog = "notion").await())
    assertEquals(listOf("notion", "calendar"), vm.state.value.connectors!!.map { it.name })
    assertEquals("notion", vm.state.value.open)
    assertFalse(vm.state.value.adding)
    assertTrue(vm.state.value.catalog.first { it.id == "notion" }.added)
    server.refuse = true
    assertFalse(vm.add(catalog = "localcal", command = "wrong").await())
    assertEquals("the command was not confirmed as it is", vm.state.value.addError)
  }

  @Test
  fun `the server's catalog, add body and sign-in answer are read as they come`() {
    val entry = ConnectorsClient.json.decodeFromString<List<CatalogEntry>>(
      """[{"id":"home_assistant","title":"Home Assistant","kind":"home_assistant","transport":"http","url":null,"url_hint":"http://homeassistant.local:8123/api/mcp","about":{"es":"Tu casa."},"own_client":false,"has_client":false,"docs":null,"added":false}]"""
    ).single()
    assertEquals("http://homeassistant.local:8123/api/mcp", entry.urlHint)
    assertEquals("Tu casa.", entry.aboutIn("es"))
    assertEquals("""{"catalog":"localcal","command":"npx x"}""", ConnectorsClient.addBody("localcal", null, null, "npx x"))
    assertEquals("""{"url":"https://a.example/mcp"}""", ConnectorsClient.addBody(null, " https://a.example/mcp ", "", null))
    assertEquals(SignInAnswer.Open("https://a.example/authorize"), ConnectorsClient.signInAnswer("""{"url":"https://a.example/authorize","connector":{"name":"a","title":"A"}}"""))
    assertTrue(ConnectorsClient.signInAnswer("""{"url":"javascript:alert(1)"}""") is SignInAnswer.Refused)
    val read = ConnectorsClient.connectors("""[{"name":"n","title":"Notion","state":"needs_sign_in","signs_in":true,"signed_in":false,"added":true,"tools":[{"name":"search","title":"Search","effect":"read","choice":"ask","chosen":false,"new":true,"destructive":false}]}]""").single()
    assertTrue(read.needsSignIn && read.signsIn && read.added)
    assertTrue(read.tools.single().new)
  }

  @Test
  fun `a connector call and a suggested connector are cards a conversation keeps`() {
    val call = ChatCards.of(Json.parseToJsonElement("""{"type":"card","kind":"connector","connector":"Google Calendar","tool":"List events","asked":["Day: mon"],"answer":"Dentist at 10:00","cut":false,"failed":false}""").jsonObject)
    assertEquals(ChatCard.ConnectorCall("Google Calendar", "List events", listOf("Day: mon"), "Dentist at 10:00"), call)
    val offer = ChatCards.of(Json.parseToJsonElement("""{"type":"card","kind":"connector_offer","entry":{"id":"notion","title":"Notion","about":{"es":"Tus páginas."}},"why":"Para leer tus apuntes"}""").jsonObject)
    assertEquals(ChatCard.ConnectorOffer("notion", "Notion", mapOf("es" to "Tus páginas."), "Para leer tus apuntes"), offer)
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
    // Each tool shows its Always, Ask or Never, grouped by what it does; a tap sets it for every agent and shows what the server kept.
    rule.onNodeWithText("Changes things").assertExists()
    rule.onNodeWithTag("tool-calendar-create-event-ask").assertIsSelected()
    rule.onNodeWithTag("tool-calendar-create-event-allow").performScrollTo().performClick()
    rule.waitUntil(3_000) { server.chosen.isNotEmpty() }
    assertEquals(Triple("calendar", "create-event", "allow"), server.chosen.single())
    rule.onNodeWithTag("tool-calendar-create-event-allow").assertIsSelected()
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
  fun `one that needs a sign-in says so on its card and asks the server for the page`() {
    val server = FakeConnectors(notion)
    rule.setContent { MaterialTheme { ConnectionsScreen(agentId = null, onBack = {}, api = server) } }
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("Needs you to sign in")).fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithTag("connector-sign-in-notion").performClick()
    rule.waitUntil(3_000) { server.signIns.isNotEmpty() }
    assertEquals(listOf("notion"), server.signIns)
  }

  @Test
  fun `the plus opens the catalog in place, and a program shows its whole command before it is added`() {
    val server = FakeConnectors()
    rule.setContent { MaterialTheme { ConnectionsScreen(agentId = null, onBack = {}, api = server) } }
    rule.onNodeWithTag("connections-add").performClick()
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("Local calendar")).fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithText("Your pages.").assertExists()
    rule.onNodeWithTag("add-localcal").performClick()
    rule.onNodeWithTag("add-command-localcal").performScrollTo().assertTextEquals("npx -y some-calendar-mcp@1.0.0")
    rule.onNodeWithText("This runs a program on your server:").assertExists()
  }

  @Test
  fun `with no connectors the screen says where they are set up`() {
    rule.setContent { MaterialTheme { ConnectionsScreen(agentId = null, onBack = {}, api = FakeConnectors()) } }
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("No connections yet")).fetchSemanticsNodes().isNotEmpty() }
  }
}
