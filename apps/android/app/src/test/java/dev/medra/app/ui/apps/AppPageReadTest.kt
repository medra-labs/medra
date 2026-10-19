package dev.medra.app.ui.apps

import dev.medra.app.data.AppEntryCall
import dev.medra.app.data.AppPageSource
import dev.medra.app.data.AppRead
import dev.medra.app.data.EntryOutcome
import dev.medra.app.data.MedraApp
import dev.medra.app.data.MedraAppDetail
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.data.RefreshOutcome
import dev.medra.app.data.Reminder
import dev.medra.app.ui.render.sandbox.ToolAnswer
import dev.openui.lang.Library
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Jose deleted the app "Agua" (template tracker) and a new one was made with the same id `agua` (template hydration).
 * Until Medra was force-stopped, opening "Agua" showed the deleted app: its page was kept per id for as long as Medra ran
 * and was never read again. An app's page is now read every time it comes to the front, and another app under the same
 * id starts from nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppPageReadTest {
  private val library = Library.parse(File("../../../packages/library/generated/library.json").readText())

  private fun agua(template: String, note: String, figure: String): String =
    """{"id": "agua", "name": "Agua", "icon": "droplet", "template": "$template", "template_name": "$template", "state": "active",
        "created": "2026-10-19", "note": "$note",
        "program": "root = Reply([h])\nh = Hero(\"droplet\", \"Agua\", \"$figure\")", "data": {"summary": {}, "entries": []}}"""

  private val tracker = agua("tracker", "App - Agua", "1.5 L of 2 L")
  private val hydration = agua("hydration", "App - Agua 2", "250 ml of 2000 ml")

  private class Server(var app: String?) : AppPageSource {
    var reads = 0
    override suspend fun read(id: String): AppRead {
      reads++
      val body = app ?: return AppRead.Gone
      return AppRead.Found(MedraAppsClient.detail(body), body)
    }
    override suspend fun get(id: String) = app?.let(MedraAppsClient::detail)
    override suspend fun refresh(id: String): Pair<RefreshOutcome, String?> = RefreshOutcome.Failed to null
    override suspend fun entry(call: AppEntryCall): EntryOutcome = EntryOutcome.Unreachable
    override suspend fun tool(id: String, name: String, args: JsonObject): Pair<ToolAnswer, MedraAppDetail?> = ToolAnswer.Failed("no") to null
    override suspend fun grant(id: String, tool: String, permission: String?): MedraAppDetail? = null
    override suspend fun setPaused(id: String, paused: Boolean) = false
    override suspend fun delete(id: String): Boolean { app = null; return true }
  }

  private inner class Phone : AppPageEnv {
    val forgotten = mutableListOf<String>()
    val seen = mutableListOf<MedraApp>()
    override fun text(id: Int) = "text"
    override suspend fun library() = library
    override suspend fun keptLive(id: String): MedraAppDetail? = null
    override suspend fun keepLive(id: String, raw: String, detail: MedraAppDetail) = Unit
    override fun reminder(id: String, reminder: Reminder?) = Unit
    override suspend fun widget(detail: MedraAppDetail) = Unit
    override fun gone(id: String) { forgotten += id }
    override fun seen(app: MedraApp) { seen += app }
  }

  @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @After fun tearDown() = Dispatchers.resetMain()

  @Test
  fun anAppDeletedAndMadeAgainWithItsIdOpensAsTheNewOne() = runTest {
    val server = Server(tracker)
    val phone = Phone()
    val page = AppViewModel("agua", source = server, env = phone, recovered = emptyFlow())
    page.shown()
    advanceUntilIdle()
    assertEquals("tracker", page.state.value.detail?.app?.template)

    // Deleted elsewhere (an agent), and a new Agua made with the same id. The page comes to the front again.
    server.app = hydration
    page.shown()
    advanceUntilIdle()

    val state = page.state.value
    assertEquals("hydration", state.detail?.app?.template)
    assertEquals("App - Agua 2", state.detail?.app?.note)
    assertFalse(state.gone)
    assertNotNull(state.screen?.piece)
    assertEquals(2, server.reads)
    // The phone is told which app is under the id now, so what it kept of the old one goes.
    assertEquals("hydration", phone.seen.last().template)
  }

  @Test
  fun aDeletedAppShowsNothingOfItAndIsForgottenOnThePhone() = runTest {
    val server = Server(tracker)
    val phone = Phone()
    val page = AppViewModel("agua", source = server, env = phone, recovered = emptyFlow())
    page.shown()
    advanceUntilIdle()

    server.app = null
    page.shown()
    advanceUntilIdle()

    val state = page.state.value
    assertTrue(state.gone)
    assertNull(state.detail)
    assertNull(state.screen)
    assertEquals(listOf("agua"), phone.forgotten)
  }

  @Test
  fun deletingFromThePageForgetsTheAppOnThePhone() = runTest {
    val server = Server(tracker)
    val phone = Phone()
    val page = AppViewModel("agua", source = server, env = phone, recovered = emptyFlow())
    page.shown()
    advanceUntilIdle()
    val ok = page.delete()
    advanceUntilIdle()
    assertTrue(ok.await())
    assertEquals(listOf("agua"), phone.forgotten)
  }

  @Test
  fun whatThePhoneKeepsForAnAppGoesWhenTheIdIsGoneOrIsAnotherApp() {
    val old = MedraAppsClient.detail(tracker).app
    val new = MedraAppsClient.detail(hydration).app
    val meditar = old.copy(id = "meditar", template = "counter", note = "App - Meditar")
    val known = mapOf("agua" to old.incarnation, "meditar" to meditar.incarnation, "gone" to "2026-10-01|tracker|App - Gone")
    // Same day, same id: the template and the note still tell the two Aguas apart.
    assertEquals(setOf("agua", "gone"), outdated(known, listOf(new, meditar)))
    assertEquals(emptySet<String>(), outdated(known.filterKeys { it != "gone" }, listOf(old, meditar)))
  }
}
