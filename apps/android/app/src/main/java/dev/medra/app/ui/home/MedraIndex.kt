package dev.medra.app.ui.home

import android.content.Context
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.ConversationStore
import dev.medra.app.data.ProfileClient
import dev.medra.app.data.RoutinesClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * What the Medra page and the drawer's search read: the conversations kept on the phone joined with the server's, the
 * person's agents and every agent's routines. Read when the page opens and when the drawer does; what was read stays while
 * the next read runs, so nothing blinks. Medra's apps come from the home, which reads them already.
 */
class MedraIndex(context: Context) {
  private val store = ConversationStore(context.applicationContext)
  private val assistant = AssistantClient()
  private val agentsClient = AgentsClient()
  private val routinesClient = RoutinesClient()
  private val profileClient = ProfileClient()
  private val state = MutableStateFlow(MedraPageData())
  val data: StateFlow<MedraPageData> = state

  suspend fun refresh() = coroutineScope {
    val talks = async {
      state.update { it.copy(conversations = withContext(Dispatchers.IO) { store.all() }) }
      val server = assistant.conversations() ?: return@async
      state.update { it.copy(conversations = withContext(Dispatchers.IO) { store.listed(server) }) }
    }
    val helpers = async {
      val agents = agentsClient.list() ?: return@async
      state.update { it.copy(agents = agents) }
      readRoutines(agents.filter { it.hired }.map { it.id })
    }
    val me = async {
      val listing = profileClient.read() ?: return@async
      state.update { it.copy(me = listing.preferences.firstOrNull { p -> p.id == "name" }?.value?.takeIf { v -> v.isNotBlank() }) }
    }
    awaitAll(talks, helpers, me)
  }

  private suspend fun readRoutines(agents: List<String>) = coroutineScope {
    val lists = agents.map { id -> async { routinesClient.list(id) } }.awaitAll()
    // An agent whose routines could not be read keeps what was read of it before.
    val before = state.value.routines.orEmpty().groupBy { it.agent }
    state.update { s -> s.copy(routines = agents.zip(lists).flatMap { (id, list) -> list ?: before[id].orEmpty() }) }
  }
}
