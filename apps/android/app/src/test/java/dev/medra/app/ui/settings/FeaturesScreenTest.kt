package dev.medra.app.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.R
import dev.medra.app.data.FeatureRow
import dev.medra.app.data.FeatureSend
import dev.medra.app.data.ServerSetting
import dev.medra.app.data.SettingChange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Funciones opcionales: grouped, with needs and hosts; a switch counts as done only when the features read back say so. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class FeaturesScreenTest {
  @get:Rule val rule = createComposeRule()

  @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

  @After fun reset() = Dispatchers.resetMain()

  private fun switch(name: String, on: Boolean, title: String = "") = ServerSetting(name, "", "switch", editable = true, value = JsonPrimitive(on), title = title)

  /** Stands in for the server: a change is kept unless [refuse]; [ignore] keeps the old value, as a server that overrides it. */
  private class FakeApi(var rows: List<FeatureRow>) : FeaturesApi {
    var refuse = false
    var ignore = false
    var reachable = true
    val heard = ArrayList<List<FeatureRow>>()

    override suspend fun list() = rows.takeIf { reachable }

    override suspend fun change(name: String, on: Boolean): SettingChange {
      if (refuse) return SettingChange.Refused("no")
      if (!ignore) rows = rows.map { r -> r.copy(settings = r.settings.map { if (it.name == name) it.copy(value = JsonPrimitive(on)) else it }, on = if (r.settings.any { it.name == name }) on else r.on) }
      return SettingChange.Kept(rows.flatMap { it.settings }.first { it.name == name })
    }
  }

  private fun rows() = listOf(
    FeatureRow("learning", true, listOf(switch("learning.enabled", true, "Receive signals"))),
    FeatureRow("form", false, listOf(switch("form.on", false, "Learned form")), depends = emptyList()),
    FeatureRow("memory.digest", true, listOf(switch("memory_digest.on", true, "Note summaries")), depends = listOf("learning"), sends = listOf(FeatureSend("model", "memory", host = "api.example.org"))),
    FeatureRow("learning.places", false, listOf(ServerSetting("learning.places.provider", "", "choice", editable = true, value = JsonPrimitive("off"), choices = listOf("off", "osm"), title = "Who names places")), depends = listOf("learning")),
  )

  @Test
  fun groups_follow_the_ids_and_unknown_ones_go_last() {
    val grouped = groupedFeatures(rows() + FeatureRow("something.new"))
    assertEquals(listOf(FeatureGroup.Learning, FeatureGroup.Memory, FeatureGroup.Other), grouped.map { it.first })
    assertEquals(listOf("learning", "learning.places"), grouped.first().second.map { it.id })
  }

  @Test
  fun a_switch_is_done_only_when_read_back() = runBlocking {
    val api = FakeApi(rows())
    val model = FeaturesViewModel(api, heard = { api.heard += it })
    assertTrue(model.turn("form.on", true))
    assertTrue(model.state.value.rows!!.first { it.id == "form" }.on)
    assertNull(model.state.value.failed)
    assertEquals(2, api.heard.size)

    api.ignore = true
    assertFalse(model.turn("form.on", false))
    assertEquals(R.string.features_not_shown, model.state.value.failed?.words)
    assertTrue(isOn(model.state.value.rows!!.first { it.id == "form" }.settings.single().value))

    api.ignore = false
    api.refuse = true
    assertFalse(model.turn("form.on", false))
    assertEquals("no", model.state.value.failed?.message)

    api.refuse = false
    api.reachable = false
    assertFalse(model.turn("form.on", false))
    assertEquals(R.string.features_not_read_back, model.state.value.failed?.words)
  }

  // Found on the emulator: "Recibir señales" turned off and on again here left the phone holding the signals it read while
  // it was off (nothing on), so "Cómo lees en Medra" did not collect until «Lo que sé de ti» was opened.
  @Test
  fun a_change_kept_reads_the_signals_again_after_the_features() = runBlocking {
    val api = FakeApi(rows())
    val order = ArrayList<String>()
    val model = FeaturesViewModel(api, heard = { order += "features" }, afterChange = { order += "signals" })
    order.clear()
    assertTrue(model.turn("learning.enabled", false))
    assertEquals(listOf("features", "signals"), order)
    order.clear()
    api.refuse = true
    assertFalse(model.turn("learning.enabled", true))
    assertEquals(emptyList<String>(), order)
  }

  @Test
  fun the_screen_shows_state_needs_hosts_and_switches() {
    val api = FakeApi(rows())
    val model = FeaturesViewModel(api)
    val opened = ArrayList<String>()
    rule.setContent {
      val state by model.state.collectAsStateWithLifecycle()
      MaterialTheme { FeaturesContent(state, {}, model::pick, { opened += it }) }
    }
    rule.onNodeWithTag("feature-switch:form.on", useUnmergedTree = true).assertIsOff().performClick()
    rule.onNodeWithTag("feature-switch:form.on", useUnmergedTree = true).assertIsOn()
    rule.onNodeWithTag("features-list").performScrollToNode(hasTestTag("feature:memory.digest"))
    rule.onNodeWithText("a model for memory · api.example.org", substring = true).assertExists()
    rule.onNodeWithTag("needs:memory.digest").assertTextEquals("Needs: Receive signals")
    rule.onNodeWithTag("features-list").performScrollToNode(hasTestTag("feature-setting:learning.places.provider"))
    rule.onNodeWithTag("feature-setting:learning.places.provider").performClick()
    assertEquals(listOf("learning.places.provider"), opened)
  }
}
