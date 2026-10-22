package dev.medra.app.ui.notifications

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.MorningChange
import dev.medra.app.data.MorningClient
import dev.medra.app.data.MorningSource
import dev.medra.app.data.NoticeSource
import dev.medra.app.data.NotificationsClient
import dev.medra.app.data.SourceAnswer
import dev.medra.app.notifications.NoticeSources
import dev.medra.app.notifications.PHONE_KIND
import dev.medra.app.notifications.SOURCE_KINDS
import dev.medra.app.notifications.orphans
import dev.medra.app.notifications.sourceLanguage
import dev.medra.app.reminders.KeptReminder
import dev.medra.app.reminders.Reminders
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the screen reads and changes, so it can be tested without a server or a phone. */
interface SourcesApi {
  suspend fun list(): List<NoticeSource>?

  /** Switches one source and does the phone's own step for it (an app's reminder scheduled or cancelled here). */
  suspend fun switch(id: String, on: Boolean): SourceAnswer

  /** The app reminders this phone keeps. */
  fun kept(): List<KeptReminder>

  /** The phone follows the reminders the server listed. */
  fun follow(sources: List<NoticeSource>)

  /** Moves the morning summary or changes its notification. True when the server took it. */
  suspend fun morning(change: MorningChange): Boolean = false

  companion object {
    fun of(context: Context, client: NotificationsClient = NotificationsClient(), morning: MorningSource = MorningClient()): SourcesApi {
      val app = context.applicationContext
      return object : SourcesApi {
        override suspend fun list() = client.sources(sourceLanguage())
        override suspend fun switch(id: String, on: Boolean) = NoticeSources.switch(app, id, on, client)
        override fun kept() = Reminders.kept(app)
        override fun follow(sources: List<NoticeSource>) = NoticeSources.follow(app, sources)
        override suspend fun morning(change: MorningChange) = morning.set(change) != null
      }
    }
  }
}

/** The sources in groups by kind, in the order the screen shows them; a kind with none is left out. */
fun grouped(sources: List<NoticeSource>): List<Pair<String, List<NoticeSource>>> =
  SOURCE_KINDS.map { kind -> kind to sources.filter { it.kind == kind } }.filter { it.second.isNotEmpty() }

data class NotificationsState(
  /** Null until the server answered, and when it could not be reached. */
  val sources: List<NoticeSource>? = null,
  val loading: Boolean = true,
  /** The last change did not reach the server: nothing changed. */
  val failed: Boolean = false,
  /** The last source switched was no longer on the server, so it left the list. */
  val gone: Boolean = false,
)

/**
 * Everything that can notify the person (docs/DECISIONS.md, "One place for everything that notifies the person"): what the
 * server lists, and the reminders this phone keeps for apps the server no longer has. Every switch shows what the server
 * answered, never what was asked for.
 */
class NotificationsViewModel(private val api: SourcesApi) : ViewModel() {
  private val _state = MutableStateFlow(NotificationsState())
  val state: StateFlow<NotificationsState> = _state

  init { load() }

  fun load() {
    viewModelScope.launch {
      val listed = api.list()
      if (listed != null) api.follow(listed)
      _state.update { it.copy(sources = listed?.let { l -> l + orphans(api.kept(), l) } ?: it.sources, loading = false) }
    }
  }

  /** Moves the morning summary or changes its notification, then reads the list again so its row says what the server has. */
  suspend fun changeMorning(change: MorningChange): Boolean {
    val ok = api.morning(change)
    if (ok) load() else _state.update { it.copy(failed = true) }
    return ok
  }

  fun switch(id: String, on: Boolean): Deferred<Boolean> =
    viewModelScope.async {
      val answer = api.switch(id, on)
      _state.update { s ->
        when (answer) {
          is SourceAnswer.Done -> s.copy(failed = false, gone = false, sources = s.sources?.map { if (it.id == answer.source.id) answer.source else it })
          SourceAnswer.Gone -> s.copy(failed = false, gone = !id.startsWith("$PHONE_KIND:"), sources = s.sources?.filterNot { it.id == id })
          SourceAnswer.Failed -> s.copy(failed = true)
        }
      }
      answer !is SourceAnswer.Failed
    }
}
