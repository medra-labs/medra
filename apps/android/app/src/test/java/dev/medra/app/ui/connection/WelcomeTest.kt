package dev.medra.app.ui.connection

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.Connection
import dev.medra.app.data.MemoryCredentials
import dev.medra.app.data.ModelRole
import dev.medra.app.data.ModelsListing
import dev.medra.app.data.NetworkView
import dev.medra.app.data.Probe
import dev.medra.app.data.Server
import dev.medra.app.data.ServerModel
import dev.medra.app.settings.ConnectionSettings
import dev.medra.app.settings.WelcomeSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** When the welcome opens by itself, and which model it names. */
class WelcomeLogicTest {
  @Test
  fun `it opens by itself only the first time, before pairing, and while it is on`() {
    val on = WelcomeSettings()
    val table = listOf(
      Triple(on, false to false, true),
      Triple(on, true to false, false),
      Triple(on, false to true, false),
      Triple(on, true to true, false),
      Triple(WelcomeSettings(enabled = false), false to false, false),
    )
    for ((settings, state, expected) in table) assertEquals("$settings $state", expected, welcomeOpensByItself(settings, seen = state.first, paired = state.second))
  }

  @Test
  fun `the model named is the role's choice, else its default, by its label and provider`() {
    val models = listOf(ServerModel("default", "Flash", "deepseek", "deepseek-flash"), ServerModel("strong", "strong", "deepseek", "deepseek-v4-pro"))
    val chosen = ModelsListing(models, listOf(ModelRole("agent:general", "agent", model = "strong", default = "default")))
    assertEquals(ModelInUse("deepseek-v4-pro", "deepseek"), modelInUse(chosen, "agent:general"))
    val byDefault = ModelsListing(models, listOf(ModelRole("agent:general", "agent", default = "default")))
    assertEquals(ModelInUse("Flash", "deepseek"), modelInUse(byDefault, "agent:general"))
    val unlisted = ModelsListing(emptyList(), listOf(ModelRole("agent:general", "agent", model = "local")))
    assertEquals(ModelInUse("local", ""), modelInUse(unlisted, "agent:general"))
    assertNull(modelInUse(chosen, "agent:other"))
  }
}

/** The welcome as the person sees it, before and after there is a server. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class WelcomeUiTest {
  @get:Rule val rule = createComposeRule()

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

  @After fun tearDown() = scope.cancel()

  private fun connection(server: Server?) =
    Connection(ConnectionSettings(defaultAddress = null), MemoryCredentials(server), { NetworkView(online = true, vpn = false) }, scope, probe = { _, _ -> Probe.Answered }).also { it.start() }

  @Test
  fun `before pairing it points to pairing, and the requests wait for a server`() {
    var connect = 0
    val tried = ArrayList<String>()
    rule.setContent { MaterialTheme { WelcomeScreen(onConnect = { connect++ }, onTry = { tried += it }, onDone = {}, connection = connection(null), readModels = { null }) } }
    rule.onNodeWithText("This is Medra").assertIsDisplayed()
    rule.onNodeWithTag("welcome-connect").performClick()
    assertEquals(1, connect)
    rule.onNodeWithTag("welcome-try-0").performScrollTo().performClick()
    assertEquals(emptyList<String>(), tried)
    rule.onNodeWithText("These can be asked once your Medra is connected.").assertExists()
  }

  @Test
  fun `once paired it says where the server is and which model answers, and a request starts a conversation`() {
    val tried = ArrayList<String>()
    var shown = 0
    var done = 0
    val listing = ModelsListing(listOf(ServerModel("default", "default", "deepseek", "deepseek-flash")), listOf(ModelRole("agent:general", "agent", default = "default")))
    rule.setContent {
      MaterialTheme {
        WelcomeScreen(onConnect = {}, onTry = { tried += it }, onDone = { done++ }, connection = connection(Server("https://medra.example.org", "t")), readModels = { listing }, onShown = { shown++ })
      }
    }
    rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag("welcome-model")).fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithText("Connected to https://medra.example.org").assertExists()
    rule.onNodeWithText("It answers with deepseek-flash, from deepseek.").assertExists()
    rule.onNodeWithTag("welcome-try-2").performScrollTo().performClick()
    assertEquals(listOf("What will the weather be like tomorrow?"), tried)
    rule.onNodeWithTag("welcome-done").performClick()
    assertEquals(1, done)
    assertEquals(1, shown)
  }
}
