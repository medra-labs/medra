package dev.medra.app.ui.apps

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.R
import dev.medra.app.data.AppEntryCall
import dev.medra.app.data.EntryOutcome
import dev.medra.app.data.MedraAppDetail
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiScreen
import dev.medra.app.data.OpenUiSessions
import dev.medra.app.widgets.WidgetSync
import dev.openui.lang.Library
import dev.openui.lang.Session
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Something changed about one app in its page, for the lists that show it (Agents & apps, the home) to follow. */
data class AppChange(val app: MedraAppDetail?, val id: String, val deleted: Boolean = false)

/** Where the app pages say what changed. The lists listen; nothing is kept. */
object AppChanges {
  private val flow = MutableSharedFlow<AppChange>(extraBufferCapacity = 16)
  val changes: SharedFlow<AppChange> = flow

  fun tell(change: AppChange) { flow.tryEmit(change) }
}

/** A line under the screen saying what came of the last thing done, kept until the next. */
data class AppNotice(val text: String, val error: Boolean = false)

data class AppPageState(
  val detail: MedraAppDetail? = null,
  val screen: OpenUiScreen? = null,
  val loading: Boolean = true,
  /** The first read failed: the backend could not be reached or the app is gone. */
  val unreachable: Boolean = false,
  /** An entry is being written. */
  val logging: Boolean = false,
  val notice: AppNotice? = null,
)

/**
 * One app's page: its screen (the template's program, filled by the backend) drawn through the same OpenUI pipeline as the
 * chat's screens, and the entries its buttons log. A button whose context names the app posts its entry to the backend
 * instead of telling the model, and the screen is drawn again from the answer, so its figures change where they are.
 */
class AppViewModel(
  private val context: Context,
  val id: String,
  private val client: MedraAppsClient = MedraAppsClient(),
) : ViewModel() {
  private val _state = MutableStateFlow(AppPageState())
  val state: StateFlow<AppPageState> = _state

  private var library: Library? = null
  private var session: Session? = null

  init { load() }

  fun load() {
    viewModelScope.launch {
      val detail = client.get(id)
      if (detail == null) {
        _state.update { it.copy(loading = false, unreachable = it.detail == null) }
        return@launch
      }
      show(detail, fresh = false)
      _state.update { it.copy(loading = false, unreachable = false) }
    }
  }

  /** The screen is read again from the program. After an entry its values start over, so the field is empty for the next. */
  private suspend fun show(detail: MedraAppDetail, fresh: Boolean) {
    val lib = library()
    val next = OpenUiSessions.open(lib, session, fresh = fresh, app = ::log) { /* An app's screen never talks to the model. */ }
    next.push(detail.program)
    next.end()
    session = next
    _state.update { it.copy(detail = detail, screen = OpenUiMapper.screen(next)) }
  }

  /** The person pressed a piece of the screen. */
  fun tap(statement: String) { session?.click(statement) }

  /** A button logged an entry. One at a time: a second press while the first is written is let go. */
  fun log(call: AppEntryCall) {
    if (_state.value.logging) return
    _state.update { it.copy(logging = true) }
    viewModelScope.launch {
      val outcome = client.entry(call.copy(app = id))
      when (outcome) {
        is EntryOutcome.Logged -> {
          show(outcome.detail, fresh = true)
          _state.update { it.copy(logging = false, notice = AppNotice(context.getString(R.string.app_logged))) }
          AppChanges.tell(AppChange(outcome.detail, id))
          // A widget that shows this app draws the new figures now, from this answer, without waiting for its refresh.
          runCatching { WidgetSync.push(context, outcome.detail) }
        }
        is EntryOutcome.Refused -> _state.update { it.copy(logging = false, notice = AppNotice(context.getString(if (outcome.paused) R.string.app_paused_refuses else R.string.app_not_logged), error = true)) }
        EntryOutcome.Unreachable -> _state.update { it.copy(logging = false, notice = AppNotice(context.getString(R.string.app_unreachable), error = true)) }
      }
    }
  }

  /** Pauses the app (it keeps everything and takes no new entries) or resumes it. */
  fun setPaused(paused: Boolean) {
    viewModelScope.launch {
      val ok = client.state(id, paused = paused)
      val detail = if (ok) client.get(id) else null
      if (detail != null) {
        show(detail, fresh = false)
        AppChanges.tell(AppChange(detail, id))
        runCatching { WidgetSync.push(context, detail) }
      }
      _state.update { it.copy(notice = if (ok) AppNotice(context.getString(if (paused) R.string.app_paused_notice else R.string.app_resumed_notice)) else AppNotice(context.getString(R.string.app_unreachable), error = true)) }
    }
  }

  /** Deletes the app and says whether it worked, for the button that asked. The note stays. */
  fun delete(): Deferred<Boolean> =
    viewModelScope.async {
      val ok = client.delete(id)
      if (ok) AppChanges.tell(AppChange(null, id, deleted = true))
      else _state.update { it.copy(notice = AppNotice(context.getString(R.string.app_unreachable), error = true)) }
      ok
    }

  fun clearNotice() = _state.update { it.copy(notice = null) }

  private suspend fun library(): Library =
    library ?: withContext(Dispatchers.IO) { Library.parse(context.assets.open("openui/library.json").bufferedReader().use { it.readText() }) }.also { library = it }
}
