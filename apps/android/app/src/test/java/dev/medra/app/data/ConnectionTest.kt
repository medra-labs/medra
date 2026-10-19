package dev.medra.app.data

import dev.medra.app.settings.ConnectionSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionTest {
  private val settings = ConnectionSettings(defaultAddress = null, firstRetryMillis = 1_000, maxRetryMillis = 8_000, retryFactor = 2.0)

  private class Fake {
    var network = NetworkView(online = true, vpn = false)
    var answer = Probe.Answered
    var probes = 0
  }

  private fun TestScope.connection(fake: Fake, server: Server? = Server("https://medra.example.org", "t"), s: ConnectionSettings = settings): Connection =
    Connection(s, MemoryCredentials(server), { fake.network }, backgroundScope, probe = { _, _ -> fake.probes++; fake.answer })

  /** Someone watches the state, as a screen does; without that the connection does not probe on its own. */
  private fun TestScope.watch(c: Connection) = backgroundScope.launch { c.state.collect { } }

  @Test
  fun the_wait_grows_and_stops_at_the_most() {
    assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 8_000L), (0..4).map { backoffMillis(it, settings) })
  }

  @Test
  fun the_reason_tells_no_network_from_no_vpn_from_no_answer() {
    assertEquals(Reason.NoNetwork, reasonFor(NetworkView(online = false, vpn = false), privateAddress = true))
    assertEquals(Reason.NoVpn, reasonFor(NetworkView(online = true, vpn = false), privateAddress = true))
    assertEquals(Reason.NoAnswer, reasonFor(NetworkView(online = true, vpn = true), privateAddress = true))
    // A public address never blames a VPN.
    assertEquals(Reason.NoAnswer, reasonFor(NetworkView(online = true, vpn = false), privateAddress = false))
  }

  @Test
  fun only_tailnet_addresses_are_private() {
    assertTrue(isPrivateAddress("https://brainserver.tail4e1627.ts.net:8444", settings))
    assertTrue(isPrivateAddress("http://100.101.46.34:8000", settings))
    assertTrue(isPrivateAddress("http://100.64.0.1", settings))
    assertFalse(isPrivateAddress("http://100.128.0.1", settings))
    assertFalse(isPrivateAddress("https://medra.example.org", settings))
    assertFalse(isPrivateAddress("http://10.0.2.2:8000", settings))
    assertFalse(isPrivateAddress("not a url", settings))
  }

  @Test
  fun a_typed_address_gets_a_scheme_and_loses_its_slash() {
    assertEquals("https://medra.example.org", cleanAddress(" medra.example.org/ "))
    assertEquals("http://10.0.2.2:8000", cleanAddress("http://10.0.2.2:8000/"))
    assertNull(cleanAddress(""))
    assertNull(cleanAddress("two words"))
  }

  @Test
  fun without_a_server_it_has_to_pair() = runTest {
    val fake = Fake()
    val c = connection(fake, server = null)
    assertEquals(Reach.NotPaired, c.check())
    assertEquals(0, fake.probes)
    // A debug build's built-in address is used before any pairing.
    val dev = connection(fake, server = null, s = settings.copy(defaultAddress = "http://10.0.2.2:8000/"))
    assertEquals(Server("http://10.0.2.2:8000", null), dev.server())
    assertFalse(dev.paired())
  }

  @Test
  fun a_refused_token_is_its_own_reason() = runTest {
    val fake = Fake().apply { answer = Probe.Refused }
    assertEquals(Reach.Unreachable(Reason.Refused), connection(fake).check())
  }

  @Test
  fun it_tries_again_with_a_growing_wait_and_recovers_by_itself() = runTest {
    val fake = Fake().apply { answer = Probe.Failed }
    val c = connection(fake)
    var recovered = 0
    backgroundScope.launch { c.recovered.collect { recovered++ } }
    watch(c)
    c.start()
    runCurrent()
    assertEquals(Reach.Unreachable(Reason.NoAnswer), c.state.value)
    assertEquals(1, fake.probes)
    advanceTimeBy(1_001)
    assertEquals(2, fake.probes)
    advanceTimeBy(2_001)
    assertEquals(3, fake.probes)
    fake.answer = Probe.Answered
    advanceTimeBy(4_001)
    assertEquals(Reach.Reachable, c.state.value)
    assertEquals(1, recovered)
    // Reachable, it waits quietly until something asks.
    advanceTimeBy(60_000)
    assertEquals(4, fake.probes)
  }

  @Test
  fun a_network_change_probes_at_once_and_starts_the_wait_over() = runTest {
    val fake = Fake().apply { answer = Probe.Failed; network = NetworkView(online = false, vpn = false) }
    val c = connection(fake)
    watch(c)
    c.start()
    runCurrent()
    assertEquals(Reach.Unreachable(Reason.NoNetwork), c.state.value)
    advanceTimeBy(1_001)
    advanceTimeBy(2_001)
    val before = fake.probes
    fake.network = NetworkView(online = true, vpn = false)
    fake.answer = Probe.Answered
    c.networkChanged()
    runCurrent()
    assertEquals(before + 1, fake.probes)
    assertEquals(Reach.Reachable, c.state.value)
  }

  @Test
  fun nobody_watching_means_no_probing_on_its_own() = runTest {
    val fake = Fake().apply { answer = Probe.Failed }
    val c = connection(fake)
    c.start()
    runCurrent()
    advanceTimeBy(30_000)
    assertEquals(1, fake.probes)
    watch(c)
    runCurrent()
    assertEquals(2, fake.probes)
  }

  @Test
  fun calls_tell_it_how_they_went() = runTest {
    val fake = Fake()
    val c = connection(fake)
    watch(c)
    c.start()
    runCurrent()
    assertEquals(Reach.Reachable, c.state.value)
    fake.answer = Probe.Failed
    c.failed()
    runCurrent()
    assertEquals(Reach.Unreachable(Reason.NoAnswer), c.state.value)
    c.answered()
    assertEquals(Reach.Reachable, c.state.value)
    c.refused()
    assertEquals(Reach.Unreachable(Reason.Refused), c.state.value)
  }

  @Test
  fun pairing_saves_the_server_and_unpairing_forgets_it() = runTest {
    val fake = Fake()
    val credentials = MemoryCredentials()
    val c = Connection(settings, credentials, { fake.network }, backgroundScope, probe = { _, _ -> fake.answer })
    var recovered = 0
    backgroundScope.launch { c.recovered.collect { recovered++ } }
    watch(c)
    c.start()
    runCurrent()
    assertEquals(Reach.NotPaired, c.state.value)
    c.pair(Server("https://medra.example.org", "secret"))
    runCurrent()
    assertEquals(Reach.Reachable, c.state.value)
    assertEquals("secret", credentials.server()?.token)
    assertEquals(1, recovered)
    // Another server, reached while the first was: the screens still read again, from the new one.
    c.pair(Server("https://other.example.org", "s2"))
    runCurrent()
    assertEquals(2, recovered)
    c.unpair()
    runCurrent()
    assertEquals(Reach.NotPaired, c.state.value)
    assertNull(credentials.server())
  }
}
