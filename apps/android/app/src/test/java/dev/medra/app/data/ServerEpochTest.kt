package dev.medra.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.medra.app.learning.ScreenChange
import dev.medra.app.learning.SignalKeep
import dev.medra.app.learning.SignalKind
import dev.medra.app.settings.ConnectionSettings
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Fix after V9: a server that forgot everything makes the phone forget what it kept of it, and only that. */
@RunWith(RobolectricTestRunner::class)
class ServerEpochTest {
  private val context = ApplicationProvider.getApplicationContext<Application>()
  private val url = "https://medra.example.org"

  @Test
  fun what_goes_from_the_phone_is_what_the_server_forgot() {
    val table = mapOf(
      PhoneKeep.Conversations to true,
      PhoneKeep.KeptReads to true,
      PhoneKeep.LiveApps to true,
      PhoneKeep.UnsentSignals to true,
      PhoneKeep.Pairing to false,
      PhoneKeep.Settings to false,
      PhoneKeep.HomeLayout to false,
      PhoneKeep.Features to false,
    )
    assertEquals("every kind is decided here", PhoneKeep.entries.toSet(), table.keys)
    assertEquals(table.filterValues { it }.keys, forgottenOnWipe())
    // The kept reads go by the same line: the person's data goes, the features (their setup) stay.
    assertEquals(setOf(KeptKind.Features), KeptKind.entries.filterNot { it.forgottenWithServer }.toSet())
  }

  @Test
  fun only_a_changed_epoch_is_a_wipe() {
    assertFalse("first sight", ServerEpoch.wiped(null, "a"))
    assertFalse("an older server says none", ServerEpoch.wiped("a", null))
    assertFalse(ServerEpoch.wiped("a", "a"))
    assertTrue(ServerEpoch.wiped("a", "b"))
    assertEquals("e1", ServerEpoch.epochOf("""{"id":"d","data_epoch":"e1"}"""))
    assertNull(ServerEpoch.epochOf("""{"id":null}"""))
  }

  private fun TestScope.connection(epoch: () -> String, kept: KeptReads): Connection =
    Connection(
      ConnectionSettings(defaultAddress = null),
      MemoryCredentials(Server(url, "t")),
      { NetworkView(true, false) },
      backgroundScope,
      probe = { _, _ -> Probe.Answered },
      kept = kept,
      transport = { method, path, _, _, _ ->
        when {
          path == "/devices/me" -> Reply(200, """{"id":"d1","data_epoch":"${epoch()}"}""")
          method == "GET" -> Reply(200, """[{"id":"general","name":"Medra"}]""")
          else -> Reply(200, "{}")
        }
      },
    )

  @Test
  fun after_the_server_forgot_everything_the_phone_forgets_its_copies_and_keeps_its_pairing() = runTest {
    var epoch = "one"
    val kept = MemoryKeptReads()
    val c = connection({ epoch }, kept)
    val store = ConversationStore(context)
    store.save(Conversation("c1", "Hola", 1, "Medra", "bot", listOf(StoredTurn("hola", "qué tal"))))
    c.request("GET", "/agents?lang=es")
    c.request("GET", "/features?lang=es")
    val signals = SignalKeep(context)
    signals.moveCursor(SignalKind.Screen, 10)
    signals.heardScreen(ScreenChange(20, true), 100)
    var heard = 0
    val listening = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { c.recovered.collect { heard++ } }

    assertFalse("the first epoch seen is only kept", ServerEpoch.check(context, c, clock = { 99 }))
    assertFalse(ServerEpoch.check(context, c, clock = { 99 }))
    assertNotNull(store.load("c1"))

    epoch = "two"
    assertTrue(ServerEpoch.check(context, c, clock = { 99 }))
    assertNull("the conversations the server forgot are gone", store.load("c1"))
    assertTrue(store.all().isEmpty())
    assertNull("the kept answers of the person's data are gone", kept.get(url, "/agents?lang=es"))
    assertNotNull("the features are the person's setup", kept.get(url, "/features?lang=es"))
    assertTrue("nothing heard before is sent after", signals.screen().isEmpty())
    assertEquals("the kind goes on from now", 99L, signals.cursor(SignalKind.Screen))
    assertEquals("the pairing stays", url, c.server()?.url)
    runCurrent()
    assertEquals("every screen reads again", 1, heard)
    listening.cancel()
    File(context.filesDir, "conversations").deleteRecursively()
  }
}
