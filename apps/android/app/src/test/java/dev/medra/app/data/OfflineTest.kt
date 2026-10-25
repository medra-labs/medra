package dev.medra.app.data

import dev.medra.app.settings.ConnectionSettings
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Batch V4: the phone without its server. Every screen that reads the server shows what it last had ([offlineRule] keeps
 * its reads), a write the person asked for is refused out loud, and what the phone holds and sends later is not.
 */
class OfflineTest {
  private val settings = ConnectionSettings(defaultAddress = null)

  /** A server that answers from [bodies] (by path without its query) while [online], and cannot be reached otherwise. */
  private class FakeServer(val bodies: Map<String, String>) {
    var online = true
    val calls = mutableListOf<String>()

    suspend fun send(method: String, path: String, body: String?, read: Int, connect: Int): Reply? {
      calls += "$method $path"
      if (!online) return null
      return if (method == "GET") Reply(200, bodies[path.substringBefore('?')] ?: "{}") else Reply(200, "{}")
    }
  }

  private fun TestScope.connection(server: FakeServer, kept: KeptReads = MemoryKeptReads(), probe: Probe = Probe.Answered): Connection =
    Connection(settings, MemoryCredentials(Server("https://medra.example.org", "t")), { NetworkView(true, false) }, backgroundScope, probe = { _, _ -> probe }, kept = kept, transport = server::send)

  /** One read of a screen: its call, and what the screen's client makes of the answer. */
  private class Read(val screen: String, val method: String, val path: String, val kind: KeptKind)

  /** Every screen that reads the server and the calls it reads with (docs/plans/v1-and-phase-6.md, V4). */
  private val screens = listOf(
    Read("home: day card", "GET", "/proactive/today", KeptKind.Home),
    Read("home: morning", "GET", "/morning?lang=es", KeptKind.Home),
    Read("home: while away", "GET", "/away?lang=es", KeptKind.Home),
    Read("home: apps", "GET", "/apps", KeptKind.Apps),
    Read("chat: conversations", "GET", "/conversations", KeptKind.Conversations),
    Read("chat: the agent", "GET", "/agents/general?lang=es", KeptKind.Agents),
    Read("Lo que sé de ti: offers", "GET", "/offers?lang=es", KeptKind.Known),
    Read("Lo que sé de ti: learning", "GET", "/learning?lang=es", KeptKind.Known),
    Read("Lo que sé de ti: the view", "GET", "/memory/about?lang=es", KeptKind.Known),
    Read("Lo que sé de ti: signals", "GET", "/signals", KeptKind.Signals),
    Read("memory", "GET", "/memory?agent=general", KeptKind.Known),
    Read("agents", "GET", "/agents?lang=es", KeptKind.Agents),
    Read("agents: tools", "GET", "/agents/general/tools", KeptKind.Agents),
    Read("routines", "GET", "/agents/general/routines", KeptKind.Routines),
    Read("routines: kinds", "GET", "/routines/schedules", KeptKind.Routines),
    Read("routines: router", "GET", "/router/agents/general", KeptKind.Routines),
    Read("wake log", "GET", "/wakes?limit=100&agent=general", KeptKind.Wakes),
    Read("wake log: away", "GET", "/wakes/away", KeptKind.Wakes),
    Read("features", "GET", "/features?lang=es-ES", KeptKind.Features),
    Read("apps: one app", "GET", "/apps/a1", KeptKind.Apps),
    Read("apps: versions", "GET", "/apps/a1/versions", KeptKind.Apps),
  )

  @Test
  fun every_screen_read_is_kept_under_its_kind() {
    for (r in screens) assertEquals(r.screen, Offline.Keep(r.kind), offlineRule(r.method, r.path))
  }

  @Test
  fun writes_are_refused_out_loud_unless_the_phone_holds_them_or_makes_them_itself() {
    val table = listOf(
      Triple("POST", "/signals", Offline.Queue),
      Triple("POST", "/conversations/c1/steer", Offline.Queue),
      Triple("POST", "/runs", Offline.Own),
      Triple("DELETE", "/devices/me", Offline.Own),
      Triple("POST", "/notifications/delivered", Offline.Background),
      Triple("POST", "/notifications/outcome", Offline.Background),
      Triple("POST", "/notifications/push", Offline.Background),
      Triple("DELETE", "/notifications/push", Offline.Background),
      Triple("POST", "/away/seen", Offline.Background),
      Triple("POST", "/proactive/refresh", Offline.Background),
      Triple("DELETE", "/conversations/c1/memory", Offline.Background),
      Triple("POST", "/conversations/c1/events", Offline.Background),
      Triple("POST", "/routines/fired", Offline.Queue),
      Triple("POST", "/routines/grants", Offline.Background),
      Triple("POST", "/routines/phone-steps/p1", Offline.Background),
      Triple("POST", "/routines/phone-steps/p1/done", Offline.Background),
      Triple("GET", "/routines/phone-steps", Offline.Live),
      // What the person asks for on the screens.
      Triple("POST", "/agents/hire", Offline.Refuse),
      Triple("POST", "/agents/a/pause", Offline.Refuse),
      Triple("POST", "/agents/a/routines", Offline.Refuse),
      Triple("DELETE", "/agents/a/routines/r", Offline.Refuse),
      Triple("POST", "/signals/kinds/screen", Offline.Refuse),
      Triple("POST", "/learning/facts/f1", Offline.Refuse),
      Triple("POST", "/offers/o1/accept", Offline.Refuse),
      Triple("POST", "/settings/learning.enabled", Offline.Refuse),
      Triple("POST", "/apps/a1/entries", Offline.Refuse),
      Triple("DELETE", "/apps/a1", Offline.Refuse),
      Triple("POST", "/conversations/c1/title", Offline.Refuse),
      Triple("POST", "/approve", Offline.Refuse),
      Triple("POST", "/morning", Offline.Refuse),
    )
    for ((method, path, rule) in table) assertEquals("$method $path", rule, offlineRule(method, path))
  }

  @Test
  fun reads_nobody_needs_from_before_are_not_kept() {
    for (path in listOf("/devices/me", "/app/latest", "/phone/actions", "/approve/x", "/notifications/pending", "/pictures?q=a",
      // A kept "verified" would silence the alarm with the server out of reach (alarm/AlarmFallback.kt).
      "/alarm-clock/tonight")) {
      assertEquals(path, Offline.Live, offlineRule("GET", path))
    }
  }

  @Test
  fun a_kept_read_comes_back_when_the_server_cannot_be_reached() = runTest {
    val server = FakeServer(mapOf("/agents" to """[{"id":"general","name":"Medra"}]"""))
    val c = connection(server)
    val online = c.request("GET", "/agents?lang=es")!!
    assertNull(online.keptAt)
    server.online = false
    val offline = c.request("GET", "/agents?lang=es")!!
    assertEquals(online.body, offline.body)
    assertNotNull(offline.keptAt)
    // Another language is another answer: nothing is made up.
    assertNull(c.request("GET", "/agents?lang=en"))
    // A read that is not kept fails as before.
    assertNull(c.request("GET", "/devices/me"))
  }

  @Test
  fun once_the_server_is_known_to_be_out_of_reach_the_kept_read_shows_at_once() = runTest {
    val server = FakeServer(mapOf("/wakes" to "[]"))
    val c = connection(server, probe = Probe.Failed)
    c.request("GET", "/wakes?limit=100")
    server.online = false
    c.check()
    assertTrue(c.state.value is Reach.Unreachable)
    val before = server.calls.size
    assertNotNull(c.request("GET", "/wakes?limit=100")!!.keptAt)
    assertEquals("no wait for a call that cannot go out", before, server.calls.size)
  }

  @Test
  fun only_a_write_the_person_asked_for_says_it_was_not_done() = runTest {
    val server = FakeServer(emptyMap()).apply { online = false }
    val c = connection(server)
    var said = 0
    backgroundScope.launch { c.refusals.collect { said++ } }
    runCurrent()
    c.request("POST", "/signals", "{}")
    c.request("POST", "/notifications/delivered", "{}")
    c.request("POST", "/runs", "{}")
    runCurrent()
    assertEquals(0, said)
    assertNull(c.request("POST", "/agents/a/pause", "{}"))
    runCurrent()
    assertEquals(1, said)
  }

  @Test
  fun every_screen_client_shows_what_it_last_had() = runTest {
    val server = FakeServer(
      mapOf(
        "/proactive/today" to """{"date":"2026-10-24","screen":"root = Reply([a])"}""",
        "/morning" to """{"on":true,"at":"07:00"}""",
        "/away" to """{"entries":[]}""",
        "/apps" to """[{"id":"a1","name":"Notas"}]""",
        "/conversations" to """{"conversations":[{"id":"c1","title":"Hola","by":"model","updated":5}]}""",
        "/agents" to """[{"id":"general","name":"Medra"}]""",
        "/offers" to """{"offers":[]}""",
        "/learning" to """{"note":"kept"}""",
        "/memory/about" to """{"sections":[]}""",
        "/signals" to """{"enabled":true,"kinds":[]}""",
        "/agents/general/routines" to "[]",
        "/routines/schedules" to """{"schedules":[]}""",
        "/wakes" to "[]",
        "/wakes/away" to "[]",
        "/features" to """{"features":[{"id":"router","on":true}]}""",
      ),
    )
    val c = connection(server)
    val learning = LearningClient(c) { "es" }
    val routines = RoutinesClient(c)
    val clients: List<Pair<String, suspend () -> Any?>> = listOf(
      "home: day card" to { DayCardClient(c).today() },
      "home: morning" to { MorningClient(c) { "es" }.get() },
      "home: while away" to { AwayClient(c).block("es") },
      "home and apps: apps" to { MedraAppsClient(c).list() },
      "chat: conversations" to { AssistantClient(c).conversations() },
      "agents" to { AgentsClient(c).list() },
      "Lo que sé de ti: offers" to { learning.offers() },
      "Lo que sé de ti: learning" to { learning.learning() },
      "Lo que sé de ti: the view" to { learning.about() },
      "Lo que sé de ti: signals" to { learning.signals() },
      "routines" to { routines.list("general") },
      "routines: kinds" to { routines.schedules() },
      "wake log" to { routines.log("general") },
      "wake log: away" to { routines.away() },
      "features" to { FeaturesClient(c).list() },
    )
    val online = clients.map { (name, read) -> name to read() }
    online.forEach { (name, value) -> assertTrue("$name read nothing online", value != null && value != DayCardResult.Unavailable && value != DayCardResult.Missing) }
    server.online = false
    for ((i, pair) in clients.withIndex()) assertEquals("${pair.first} offline", online[i].second, pair.second())
  }

  @Test
  fun kept_reads_survive_on_disk_and_go_by_kind() {
    val dir = Files.createTempDirectory("kept").toFile()
    val kept = FileKeptReads(dir)
    kept.put("https://s", "/agents?lang=es", KeptKind.Agents, "[1]", 1_000)
    kept.put("https://s", "/features?lang=es", KeptKind.Features, "{}", 1_000)
    val again = FileKeptReads(dir)
    assertEquals("[1]", again.get("https://s", "/agents?lang=es")!!.body)
    assertNull("another server is another answer", again.get("https://t", "/agents?lang=es"))
    again.forget(KeptKind.entries.filter { it.forgottenWithServer }.toSet())
    assertNull(again.get("https://s", "/agents?lang=es"))
    assertNotNull("the features are the person's setup, which the server keeps", again.get("https://s", "/features?lang=es"))
    dir.deleteRecursively()
  }

  @Test
  fun the_server_coming_back_is_heard() = runTest {
    val server = FakeServer(emptyMap())
    var probe = Probe.Failed
    val c = Connection(settings, MemoryCredentials(Server("https://medra.example.org", "t")), { NetworkView(true, false) }, backgroundScope, probe = { _, _ -> probe }, transport = server::send)
    c.check()
    val heard = backgroundScope.launch { c.recovered.first() }
    runCurrent()
    probe = Probe.Answered
    c.check()
    runCurrent()
    assertTrue(heard.isCompleted)
  }
}
