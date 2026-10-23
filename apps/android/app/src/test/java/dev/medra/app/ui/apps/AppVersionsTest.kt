package dev.medra.app.ui.apps

import dev.medra.app.data.AppEntryCall
import dev.medra.app.data.AppPageSource
import dev.medra.app.data.AppRead
import dev.medra.app.data.AppVersion
import dev.medra.app.data.EntryOutcome
import dev.medra.app.data.MedraApp
import dev.medra.app.data.MedraAppDetail
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.data.RefreshOutcome
import dev.medra.app.data.Reminder
import dev.medra.app.data.RestoreOutcome
import dev.medra.app.settings.RemovalKind
import dev.medra.app.settings.RemovalSettings
import dev.medra.app.ui.actions.Removals
import dev.medra.app.ui.render.sandbox.ToolAnswer
import dev.openui.lang.Library
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** An app's versions on its page: the list as the server gives it, going back with Undo, and a copy that opens. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppVersionsTest {
  private val library = Library.parse(File("../../../packages/library/generated/library.json").readText())

  private fun agua(figure: String, name: String = "Agua", id: String = "agua"): String =
    """{"id": "$id", "name": "$name", "icon": "droplet", "template": "hydration", "state": "active", "created": "2026-10-23",
        "program": "root = Reply([h])\nh = Hero(\"droplet\", \"$name\", \"$figure\")", "data": {"summary": {}, "entries": []}}"""

  /** A server with three versions of Agua: 1 by the maker, 2 by an agent, 3 by the person, which it shows now. */
  private class Server(val looks: Map<Int, String>, val unchanged: Boolean = false) : AppPageSource {
    var current = 3
    val restored = mutableListOf<Int>()
    var copied: Pair<Boolean?, String?>? = null
    var copy: String? = null
    private val made = mutableListOf(
      AppVersion(1, "2026-10-23T10:00:00+02:00", "maker", summary = "Pantalla nueva"),
      AppVersion(2, "2026-10-23T11:00:00+02:00", "agent", agent = "planner", summary = "Meta de 2 L"),
      AppVersion(3, "2026-10-23T12:00:00+02:00", "person", summary = "Color nuevo"),
    )
    override suspend fun read(id: String): AppRead = AppRead.Found(MedraAppsClient.detail(looks.getValue(current)), looks.getValue(current))
    override suspend fun get(id: String) = MedraAppsClient.detail(looks.getValue(current))
    override suspend fun refresh(id: String): Pair<RefreshOutcome, String?> = RefreshOutcome.Failed to null
    override suspend fun entry(call: AppEntryCall): EntryOutcome = EntryOutcome.Unreachable
    override suspend fun tool(id: String, name: String, args: JsonObject): Pair<ToolAnswer, MedraAppDetail?> = ToolAnswer.Failed("no") to null
    override suspend fun grant(id: String, tool: String, permission: String?): MedraAppDetail? = null
    override suspend fun setPaused(id: String, paused: Boolean) = false
    override suspend fun delete(id: String) = false
    override suspend fun versions(id: String): List<AppVersion> {
      val newest = made.maxOf { it.n }
      return made.sortedByDescending { it.n }.map { it.copy(current = it.n == newest) }
    }
    override suspend fun agentNames() = mapOf("planner" to "Planificador")
    override suspend fun restore(id: String, n: Int): RestoreOutcome {
      restored += n
      // Back to how it already looks: the server changes nothing and adds no version.
      if (unchanged) return RestoreOutcome.Restored(MedraAppsClient.detail(looks.getValue(current)))
      // Going back is a version of its own, with the look of the one gone back to.
      val look = made.first { it.n == n }
      made += AppVersion(made.maxOf { it.n } + 1, null, "person", summary = "Vuelta a ${look.summary}")
      current = n
      return RestoreOutcome.Restored(MedraAppsClient.detail(looks.getValue(n)))
    }
    override suspend fun copy(id: String, data: Boolean?, language: String?): MedraAppDetail? {
      copied = data to language
      return copy?.let(MedraAppsClient::detail)
    }
    override suspend fun copiesData() = true
  }

  private inner class Phone : AppPageEnv {
    override fun text(id: Int) = "%1\$s"
    override suspend fun library() = library
    override suspend fun keptLive(id: String): MedraAppDetail? = null
    override suspend fun keepLive(id: String, raw: String, detail: MedraAppDetail) = Unit
    override fun reminder(id: String, reminder: Reminder?) = Unit
    override suspend fun widget(detail: MedraAppDetail) = Unit
    override fun gone(id: String) = Unit
    override fun seen(app: MedraApp) = Unit
  }

  @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @After fun tearDown() = Dispatchers.resetMain()

  @Test
  fun goingBackShowsThatVersionAtOnceAndUndoTakesItToTheOneBefore() = runTest {
    val server = Server(mapOf(1 to agua("1 L"), 2 to agua("2 L"), 3 to agua("3 L")))
    val removals = Removals(this, RemovalSettings(undoMillis = 60_000))
    val page = AppViewModel("agua", source = server, env = Phone(), recovered = emptyFlow(), removals = removals)
    page.shown()
    page.loadVersions()
    advanceUntilIdle()
    val listed = page.state.value.versions!!
    assertEquals(listOf(3, 2, 1), listed.map { it.n })
    assertTrue(listed.first().current)
    assertEquals("Planificador", page.state.value.agentNames["planner"])

    // Run what is due now only: advancing the clock would let the Undo's time run out.
    page.restore(1)
    runCurrent()
    assertEquals(listOf(1), server.restored)
    // The page shows the version gone back to, and the list has the new one at the top as the current one.
    assertEquals(1, server.current)
    assertEquals(4, page.state.value.versions!!.first { it.current }.n)
    val toast = removals.pending.value.single()
    assertEquals(RemovalKind.AppRestored, toast.kind)
    assertEquals("Agua", toast.title)

    // Undo goes back to the version it showed before (3), as one more version.
    removals.undo(toast.id)
    runCurrent()
    assertEquals(listOf(1, 3), server.restored)
    assertEquals(3, server.current)
    assertEquals(5, page.state.value.versions!!.first { it.current }.n)
  }

  @Test
  fun goingBackToHowItAlreadyLooksSaysSoAndOffersNoUndo() = runTest {
    // On the emulator, "Volver a esta versión" on a version with the look it already had showed an Undo for nothing.
    val server = Server(mapOf(3 to agua("3 L")), unchanged = true)
    val removals = Removals(this, RemovalSettings(undoMillis = 60_000))
    val page = AppViewModel("agua", source = server, env = Phone(), recovered = emptyFlow(), removals = removals)
    page.shown()
    page.loadVersions()
    advanceUntilIdle()
    page.restore(1)
    runCurrent()
    assertEquals(listOf(1), server.restored)
    assertTrue(removals.pending.value.isEmpty())
    assertEquals("Agua", page.state.value.notice?.text)
  }

  @Test
  fun aCopyAsksOnlyAboutTheDataStartsFromTheServersSettingAndOpens() = runTest {
    val server = Server(mapOf(3 to agua("3 L"))).apply { copy = agua("3 L", name = "Agua (copia)", id = "agua-2") }
    val page = AppViewModel("agua", source = server, env = Phone(), recovered = emptyFlow())
    page.shown()
    page.loadCopyDefault()
    advanceUntilIdle()
    assertTrue(page.state.value.copiesData)
    var opened: MedraApp? = null
    page.duplicate(data = false, language = "es") { opened = it }
    advanceUntilIdle()
    assertEquals(false to "es", server.copied)
    assertEquals("agua-2", opened?.id)
    assertEquals("Agua (copia)", opened?.name)
  }
}
