package dev.medra.app.ui.apps

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.Conversation
import dev.medra.app.data.ConversationStore
import dev.medra.app.data.MedraAppsClient
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Medra inside an app instead of an agent of the app's own: what the phone reads from the server and what it keeps of a
 * conversation opened from an app. Each agent's level in each app is in ui/agents/AppAccessTest.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
class AppMedraTest {
  private val row = """{"id": "correr", "name": "Correr", "icon": "footprints", "template": "tracker", "template_name": "Tracker", "note": "", "store": "correr-1a2b3c", "created": "2026-10-19", "program": "root = Reply([])", "data": {"entries": [], "summary": {}}"""

  @Test
  fun theAppSaysItsLatestConversationWithMedra() {
    val now = MedraAppsClient.detail("$row, \"conversation\": \"c9\"}")
    assertEquals("c9", now.conversation)
    val older = MedraAppsClient.detail("$row, \"agent_access\": \"deny\", \"agent\": {\"on\": true, \"conversation\": \"c1\"}}")
    assertNull(older.conversation)
  }

  @Test
  fun anAppKeepsItsIdentityWhenItsNoteMovesIntoAStore() {
    fun app(text: String) = MedraAppsClient.app(Json.parseToJsonElement(text) as JsonObject)
    val before = app("""{"id": "agua", "template": "hydration", "note": "App - Agua 3", "created": "2026-10-19"}""")
    val after = app("""{"id": "agua", "template": "hydration", "note": "App - Agua 3", "store": "agua-9f8e7d", "created": "2026-10-19"}""")
    assertEquals(before.incarnation, after.incarnation)
    val fresh1 = app("""{"id": "agua", "template": "hydration", "store": "agua-111111", "created": "2026-10-20"}""")
    val fresh2 = fresh1.copy(store = "agua-222222")
    assertTrue(fresh1.incarnation != fresh2.incarnation) // made again the same day under the same id: another app
  }

  @Test
  fun aConversationKeepsTheAppItWasOpenedFromAndAnOlderOneHasNone() {
    val dir = Files.createTempDirectory("conversations").toFile()
    val store = ConversationStore(dir)
    store.save(Conversation("c1", "Agua", 1L, "Medra", "sparkles", emptyList(), app = "agua", appName = "Agua"))
    assertEquals("agua" to "Agua", store.load("c1")!!.let { it.app to it.appName })
    dir.resolve("c2.json").writeText("""{"id": "c2", "title": "Hola", "updated": 2, "agent": "Medra", "icon": "sparkles", "turns": []}""")
    assertEquals("", store.load("c2")!!.app)
  }
}
