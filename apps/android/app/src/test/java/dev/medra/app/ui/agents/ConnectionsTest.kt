package dev.medra.app.ui.agents

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertCountEquals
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
import dev.medra.app.data.ConnectorSetup
import dev.medra.app.data.GuideStep
import dev.medra.app.data.SetupField
import dev.medra.app.data.SetupGuide
import dev.medra.app.ui.components.PickerItem
import dev.medra.app.ui.components.PickerSearch
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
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
  val addedValues = ArrayList<Map<String, String>>()
  val chosen = ArrayList<Triple<String, String, String?>>()
  var signIn: SignInAnswer = SignInAnswer.Connected(null)
  val signIns = ArrayList<String>()

  val searched = ArrayList<String>()
  val setups = ArrayList<Triple<String, Map<String, String?>, String?>>()
  var setupAnswer: (String, Map<String, String?>) -> Connector? = { name, _ -> held[name] }

  override suspend fun catalog(query: String): List<CatalogEntry> {
    searched += query
    return entries.filter { query.isBlank() || it.title.contains(query, ignoreCase = true) }
  }

  override suspend fun setup(name: String, values: Map<String, String?>, setup: String?): ConnectorAnswer {
    setups += Triple(name, values, setup)
    val next = setupAnswer(name, values) ?: return ConnectorAnswer.Refused("the server said no")
    held[name] = next
    return ConnectorAnswer.Done(next)
  }

  override suspend fun add(catalog: String?, url: String?, title: String?, command: String?, registry: String?, values: Map<String, String>, setup: String?): ConnectorAnswer {
    added += listOf(catalog, url, title, command)
    addedValues += values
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
    rule.onNodeWithText("Your server is missing MEDRA_HA_TOKEN. Whoever runs it can add it.").assertExists()

    rule.onNodeWithText("Google Calendar").performClick()
    rule.onNodeWithText("Create event").performScrollTo().assertExists()
    // Each tool shows its Always, Ask or Never, grouped by what it does; a tap sets it for every agent and shows what the server kept.
    rule.onNodeWithText("Changes things").assertExists()
    rule.onNodeWithTag("tool-calendar-create-event").performScrollTo().assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Ask")))
    rule.onNodeWithTag("tool-calendar-create-event").performClick()
    rule.onNodeWithTag("tool-calendar-create-event-option-allow").performClick()
    rule.waitUntil(3_000) { server.chosen.isNotEmpty() }
    assertEquals(Triple("calendar", "create-event", "allow"), server.chosen.single())
    rule.onNodeWithTag("tool-calendar-create-event").assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Always")))
    rule.onNodeWithText("Planner").performScrollTo().performClick()
    rule.waitUntil(3_000) { server.changes.isNotEmpty() }
    assertEquals(Triple("calendar", null, listOf("general", "planner")), server.changes.last())

    rule.onNodeWithTag("connector-switch-calendar").performScrollTo().assertIsOn().performClick()
    rule.waitUntil(3_000) { server.changes.size == 2 }
    rule.onNodeWithTag("connector-switch-calendar").assertIsOff()
    assertEquals(Triple("calendar", false, null), server.changes.last())
  }

  @Test
  fun `once the agents outgrow the chips, who can use it is the searchable picker, picking several`() {
    val server = FakeConnectors(calendar)
    val settings = dev.medra.app.settings.PickerSettings(chipsUpTo = 1)
    assertTrue(agentsNeedPicker(2, settings))
    assertFalse(agentsNeedPicker(6, dev.medra.app.settings.PickerSettings()))
    rule.setContent { MaterialTheme { ConnectionsScreen(agentId = null, onBack = {}, api = server, pickerSettings = settings) } }
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("Google Calendar")).fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithText("Google Calendar").performClick()
    rule.onNodeWithTag("connector-agents-calendar-trigger").performScrollTo().assertTextContains("Medra").performClick()
    rule.onNodeWithTag("connector-agents-calendar-search").performTextInput("plan")
    rule.onNodeWithTag("connector-agents-calendar-item-general").assertDoesNotExist()
    rule.onNodeWithTag("connector-agents-calendar-item-planner").assertIsNotSelected().performClick()
    rule.waitUntil(3_000) { server.changes.isNotEmpty() }
    assertEquals(Triple("calendar", null, listOf("general", "planner")), server.changes.last())
    // It stays open to pick more, and both are checked now.
    rule.onNodeWithTag("connector-agents-calendar-item-planner").assertIsSelected()
    rule.onNodeWithTag("connector-agents-calendar-trigger").assertTextContains("Medra, Planner")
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
    // What the screen is for waits behind the title's info icon, and names the agent.
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("Can use it: Medra")).fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithTag("title-note").performClick()
    rule.onNodeWithText("Turn an MCP server on for Planner and it can use its tools. A tool that changes something still asks first.").assertExists()
    rule.onNodeWithText("Can use it: Medra").assertExists()
    // A secret the server lacks is the one reason shown, not the server's own words beside it.
    rule.onNodeWithText("Your server is missing MEDRA_HA_TOKEN. Whoever runs it can add it.").assertExists()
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
    rule.onNodeWithTag("add-catalog-trigger").performClick()
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("Local calendar")).fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithText("Your pages.").assertExists()
    rule.onNodeWithTag("add-catalog-item-localcal").performClick()
    rule.onNodeWithTag("add-command-localcal").performScrollTo().assertTextEquals("npx -y some-calendar-mcp@1.0.0")
    rule.onNodeWithText("This runs a program on your server:").assertExists()
  }

  @Test
  fun `one that needs a token says why, shows its guide and fields, and shows what the server reached with it`() {
    val guide = SetupGuide("token", mapOf("en" to "A token or API key"), steps = listOf(GuideStep(mapOf("en" to "Make one in your account."), link = "https://example.com/tokens")))
    val keyed =
      Connector(
        name = "keyed",
        title = "Keyed",
        transport = "http",
        state = "needs_setup",
        reason = "missing",
        added = true,
        setup = ConnectorSetup("token", fields = listOf(SetupField("token", mapOf("en" to "Token or API key"))), guide = guide),
      )
    val server = FakeConnectors(keyed).apply { setupAnswer = { name, values -> if (values["token"] == "sk-good") held.getValue(name).copy(state = "connected", reason = null, setup = held.getValue(name).setup.copy(fields = listOf(SetupField("token", set = true)))) else held.getValue(name).copy(reason = "refused", setup = held.getValue(name).setup.copy(fields = listOf(SetupField("token", mapOf("en" to "Token or API key"), set = true, refused = true)))) } }
    rule.setContent { MaterialTheme { ConnectionsScreen(agentId = null, onBack = {}, api = server) } }
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("Needs setting up")).fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithText("It needs what is asked below.").assertExists()
    rule.onNodeWithText("A token or API key").assertExists()
    rule.onNodeWithText("Make one in your account.").performScrollTo().assertExists()
    rule.onNodeWithTag("setup-field-keyed-token").performScrollTo().performTextInput("sk-bad")
    rule.onNodeWithTag("setup-save-keyed").performScrollTo().performClick()
    rule.waitUntil(3_000) { server.setups.isNotEmpty() }
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("The service refused the key or token you saved. It stays kept until you type a new one below.")).fetchSemanticsNodes().isNotEmpty() }
    // The refused token stays kept and marked, and the action replaces it in place.
    rule.onNodeWithText("Token or API key · refused").assertExists()
    rule.onNodeWithText("Refused. Type a new one to replace it").assertExists()
    rule.waitUntil(5_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("Replace and check")).fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithTag("setup-field-keyed-token").performScrollTo().performTextInput("sk-good")
    rule.onNodeWithTag("setup-save-keyed").performScrollTo().performClick()
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("Connected")).fetchSemanticsNodes().isNotEmpty() }
    assertEquals(listOf(mapOf("token" to "sk-bad"), mapOf("token" to "sk-good")), server.setups.map { it.second })
  }

  @Test
  fun `the catalog is searched on the server, and a service that needs your own client shows the callback to paste`() {
    val server = FakeConnectors()
    server.entries =
      listOf(
        CatalogEntry(
          "google_calendar",
          "Google Calendar",
          url = "https://calendarmcp.googleapis.com/mcp/v1",
          setup = "own_client",
          fields = listOf(SetupField("client_id", mapOf("en" to "Client ID"), secret = false), SetupField("client_secret", mapOf("en" to "Client secret"), required = false)),
          guide = SetupGuide("google_calendar", mapOf("en" to "Google Calendar: your own OAuth client"), steps = listOf(GuideStep(mapOf("en" to "Paste this address:"), copy = "https://medra.example.ts.net/connectors/oauth/callback", copies = "callback_url"))),
        ),
        CatalogEntry("io.github.acme/weather", "Weather", url = "https://weather.example/mcp", source = "registry", about = mapOf("en" to "Forecasts")),
      )
    rule.setContent { MaterialTheme { ConnectionsScreen(agentId = null, onBack = {}, api = server, pickerSettings = dev.medra.app.settings.PickerSettings(searchDelayMillis = 0)) } }
    rule.onNodeWithTag("connections-add").performClick()
    rule.onNodeWithTag("add-catalog-trigger").performClick()
    rule.onNodeWithTag("add-catalog-search").performTextInput("weath")
    rule.waitUntil(3_000) { server.searched.contains("weath") }
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag("add-catalog-item-google_calendar")).fetchSemanticsNodes().isEmpty() }
    rule.onNodeWithText("From the public registry · Forecasts").assertExists()
    rule.onNodeWithTag("add-catalog-search").performTextReplacement("calendar")
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag("add-catalog-item-google_calendar")).fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithTag("add-catalog-item-google_calendar").performClick()
    rule.onNodeWithText("The access has to be set up once on the service's site, with guided steps.").performScrollTo().assertExists()
    rule.onNodeWithTag("add-guide-google_calendar-copy-0").performScrollTo().assertTextEquals("https://medra.example.ts.net/connectors/oauth/callback")
    rule.onNodeWithTag("add-field-google_calendar-client_id").performScrollTo().performTextInput("123.apps.googleusercontent.com")
    rule.onNodeWithTag("add-field-google_calendar-client_secret").performScrollTo().performTextInput("GOCSPX-made-up")
    rule.onNodeWithTag("add-do-google_calendar").performScrollTo().performClick()
    rule.waitUntil(3_000) { server.addedValues.isNotEmpty() }
    assertEquals(mapOf("client_id" to "123.apps.googleusercontent.com", "client_secret" to "GOCSPX-made-up"), server.addedValues.single())
  }

  @Test
  fun `the picker's search folds accents and case and ranks the closer name first`() {
    val items = listOf(PickerItem("a", "Planner", names = listOf("calendar sync")), PickerItem("b", "Calendário"), PickerItem("c", "My calendar"))
    assertEquals("b", PickerSearch.filter("calendario", items).map { it.key }.first())
    assertEquals(listOf("b", "c", "a"), PickerSearch.filter("cal", items).map { it.key })
    assertEquals(emptyList<String>(), PickerSearch.filter("zzz", items).map { it.key })
    assertEquals(items, PickerSearch.filter("  ", items))
    // Any list takes the same rule by the names it gives (the home's Add sheet: blocks, widgets, apps).
    assertEquals(listOf("Calendário", "My calendar"), PickerSearch.filterBy("cal", listOf("Weather", "My calendar", "Calendário")) { listOf(it) })
  }

  @Test
  fun `with no connectors the screen offers the catalog and what each gives, never a config file`() {
    val server = FakeConnectors()
    server.entries =
      listOf(
        CatalogEntry("google_calendar", "Google Calendar", setup = "own_client", about = mapOf("en" to "Your agents can look at your events and free time.")),
        CatalogEntry("github", "GitHub", setup = "sign_in", about = mapOf("en" to "Your agents can read your repositories.")),
        CatalogEntry("io.github.acme/weather", "Weather", source = "registry"),
      )
    rule.setContent { MaterialTheme { ConnectionsScreen(agentId = null, onBack = {}, api = server) } }
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag("starter-github")).fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithText("No MCP servers yet").assertExists()
    rule.onNodeWithText("Your agents can look at your events and free time.").assertExists()
    rule.onAllNodes(androidx.compose.ui.test.hasText("medra.toml", substring = true)).assertCountEquals(0)
    rule.onAllNodes(androidx.compose.ui.test.hasTestTag("starter-io.github.acme/weather")).assertCountEquals(0)
    // A tap opens the service, ready to add.
    rule.onNodeWithTag("starter-github").performClick()
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag("add-detail-github")).fetchSemanticsNodes().isNotEmpty() }
  }

  @Test
  fun `the empty screen offers only the server's own services not added yet`() {
    val entries = listOf(CatalogEntry("a", "A"), CatalogEntry("b", "B", added = true), CatalogEntry("c", "C", source = "registry"))
    assertEquals(listOf("a"), starterServices(entries).map { it.id })
  }
}
