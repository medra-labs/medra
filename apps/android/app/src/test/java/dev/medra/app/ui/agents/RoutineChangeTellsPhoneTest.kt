package dev.medra.app.ui.agents

import dev.medra.app.data.RoutineResult
import dev.medra.app.data.RoutinesClient
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every change the server keeps tells the phone, so a routine turned on listens at once; a refusal or a read does not. */
class RoutineChangeTellsPhoneTest {
  private val saved = RoutineResult.Saved(RoutinesClient.routines("""[{"id":"r1","agent":"general","name":"Cargar","conversation":"c","paused":false}]""").single())

  private fun api(result: RoutineResult, deleted: Boolean) = object : RoutinesApi {
    override suspend fun list(agent: String) = emptyList<dev.medra.app.data.Routine>()
    override suspend fun create(agent: String, body: String) = result
    override suspend fun update(agent: String, id: String, body: String) = result
    override suspend fun delete(agent: String, id: String) = deleted
    override suspend fun wake(agent: String, id: String) = true
    override suspend fun log(agent: String?) = null
    override suspend fun agent(id: String) = null
    override suspend fun takeTemplate(agent: String, id: String) = result
  }

  @Test
  fun `each kind of change tells the phone only when the server kept it`() = runTest {
    var told = 0
    val kept = api(saved, deleted = true).thenTell { told++ }
    kept.create("general", "{}")
    kept.update("general", "r1", "{}")
    kept.delete("general", "r1")
    kept.takeTemplate("general", "r1")
    assertEquals(4, told)
    kept.list("general")
    kept.wake("general", "r1")
    assertEquals(4, told)
    val refused = api(RoutineResult.Refused("no"), deleted = false).thenTell { told++ }
    refused.create("general", "{}")
    refused.update("general", "r1", "{}")
    refused.delete("general", "r1")
    refused.takeTemplate("general", "r1")
    assertEquals(4, told)
  }
}
