package dev.medra.app.learning

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.medra.app.data.Connection
import dev.medra.app.data.FeatureRow
import dev.medra.app.data.FeaturesClient
import dev.medra.app.data.LearningClient
import dev.medra.app.data.MemoryCredentials
import dev.medra.app.data.NetworkView
import dev.medra.app.data.Probe
import dev.medra.app.data.Reply
import dev.medra.app.data.Server
import dev.medra.app.data.SignalsState
import dev.medra.app.settings.ConnectionSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The app's start and every return of the server read the signals' switches as well as the features, through
 * [Collectors.refresh], so a switch turned on elsewhere starts its collector without opening "Lo que sé de ti".
 */
@RunWith(RobolectricTestRunner::class)
class SwitchesRefreshTest {
  private val context = ApplicationProvider.getApplicationContext<Application>()

  @Test
  fun the_features_and_the_signals_are_both_read_and_handed_on() = runTest {
    var online = true
    val c = Connection(
      ConnectionSettings(defaultAddress = null),
      MemoryCredentials(Server("https://medra.example.org", "t")),
      { NetworkView(true, false) },
      backgroundScope,
      probe = { _, _ -> Probe.Answered },
      transport = { _, path, _, _, _ ->
        if (!online) null
        else when (path.substringBefore('?')) {
          "/signals" -> Reply(200, """{"enabled":true,"kinds":[{"kind":"screen","on":true}]}""")
          "/features" -> Reply(200, """{"features":[{"id":"signal.screen","on":true}]}""")
          else -> Reply(404, "")
        }
      },
    )
    val signals = mutableListOf<Pair<SignalsState, Boolean>>()
    val features = mutableListOf<List<FeatureRow>>()
    suspend fun refresh() = Collectors.refresh(context, LearningClient(c), FeaturesClient(c), sync = { _, s, soon -> signals += s to soon }, featuresHeard = { _, rows -> features += rows })

    assertTrue(refresh())
    assertEquals(listOf("signal.screen"), features.single().map { it.id })
    val (state, soon) = signals.single()
    assertTrue(state.enabled)
    assertEquals(listOf("screen"), state.kinds.filter { it.on }.map { it.kind })
    assertTrue("a kind switched on elsewhere sends its first batch at once", soon)

    // Without the server, the switches last heard stay (the kept answer is the same one), and nothing new is made up.
    online = false
    refresh()
    assertTrue(signals.all { it.first == state })
  }

  @Test
  fun a_server_never_reached_leaves_the_switches_as_they_were() = runTest {
    val c = Connection(ConnectionSettings(defaultAddress = null), MemoryCredentials(Server("https://medra.example.org", "t")), { NetworkView(true, false) }, backgroundScope, probe = { _, _ -> Probe.Failed }, transport = { _, _, _, _, _ -> null })
    var called = false
    assertFalse(Collectors.refresh(context, LearningClient(c), FeaturesClient(c), sync = { _, _, _ -> called = true }, featuresHeard = { _, _ -> called = true }))
    assertFalse(called)
  }
}
