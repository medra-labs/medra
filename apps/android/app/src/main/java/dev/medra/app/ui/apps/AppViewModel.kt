package dev.medra.app.ui.apps

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.R
import dev.medra.app.data.AppEntryCall
import dev.medra.app.data.EntryOutcome
import dev.medra.app.data.LiveCache
import dev.medra.app.data.RefreshOutcome
import dev.medra.app.settings.AppsSettings
import java.time.Instant
import dev.medra.app.data.MedraAppDetail
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiScreen
import dev.medra.app.data.OpenUiSessions
import dev.medra.app.widgets.WidgetSync
import dev.medra.app.reminders.Reminders
import dev.medra.app.ui.render.sandbox.ToolAnswer
import dev.medra.app.ui.render.sandbox.grantsOf
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import dev.openui.lang.Library
import dev.openui.lang.Session
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import dev.medra.app.data.Connection
import kotlinx.coroutines.flow.Flow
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
  /** A live app's next screen is being made: the last one shows dimmed with a status line. */
  val making: Boolean = false,
) {
  val phase: LivePhase? get() = livePhase(detail?.live, making)
}

/**
 * One app's page: its screen (the template's program, filled by the backend) drawn through the same OpenUI pipeline as the
 * chat's screens, and the entries its buttons log. A button whose context names the app posts its entry to the backend
 * instead of telling the model, and the screen is drawn again from the answer, so its figures change where they are.
 */
class AppViewModel(
  private val context: Context,
  val id: String,
  private val settings: AppsSettings = AppsSettings(),
  private val client: MedraAppsClient = MedraAppsClient(options = settings),
  recovered: Flow<Unit> = Connection.shared().recovered,
) : ViewModel() {
  private val _state = MutableStateFlow(AppPageState())
  val state: StateFlow<AppPageState> = _state

  private var library: Library? = null
  private var session: Session? = null

  init {
    load()
    // The server can be reached again: a page that could not be read is read now, with no tap.
    viewModelScope.launch { recovered.collect { if (_state.value.unreachable || _state.value.detail == null) load() } }
  }

  fun load() {
    viewModelScope.launch {
      // A live app opens on its last screen kept on the phone; when that one is due, the read below makes the next one
      // first, so it shows dimmed while it waits.
      if (_state.value.detail == null && settings.keepLastLiveScreen) {
        val kept = withContext(Dispatchers.IO) { LiveCache.get(context, id) }
        if (kept != null) {
          show(kept, fresh = false)
          _state.update { it.copy(making = isDue(kept.live, Instant.now())) }
        }
      }
      val read = client.getRaw(id)
      if (read == null) {
        _state.update { it.copy(loading = false, making = false, unreachable = it.detail == null) }
        return@launch
      }
      val (detail, raw) = read
      keep(detail, raw)
      show(detail, fresh = false)
      _state.update { it.copy(loading = false, making = false, unreachable = false) }
    }
  }

  private suspend fun keep(detail: MedraAppDetail, raw: String) {
    if (settings.keepLastLiveScreen && detail.live != null) withContext(Dispatchers.IO) { LiveCache.put(context, id, raw, detail) }
  }

  /**
   * Makes a live app's screen again now, and says what came of it for the button that asked. While it works the screen
   * shows dimmed; on a refusal (too soon) or a miss it is left as it was.
   */
  fun refresh(): Deferred<RefreshOutcome> =
    viewModelScope.async {
      _state.update { it.copy(making = true) }
      val (outcome, raw) = client.refresh(id)
      if (outcome is RefreshOutcome.Made) {
        if (raw != null) keep(outcome.detail, raw)
        show(outcome.detail, fresh = false)
        AppChanges.tell(AppChange(outcome.detail, id))
        runCatching { WidgetSync.push(context, outcome.detail) }
      }
      _state.update { it.copy(making = false) }
      outcome
    }

  /** The screen is read again from the program. After an entry its values start over, so the field is empty for the next. */
  private suspend fun show(detail: MedraAppDetail, fresh: Boolean) {
    val lib = library()
    val next = OpenUiSessions.open(lib, session, fresh = fresh, app = ::log) { /* An app's screen never talks to the model. */ }
    next.push(detail.program)
    next.end()
    session = next
    _state.update { it.copy(detail = detail, screen = OpenUiMapper.screen(next)) }
    // The reminder follows what the backend says, so changing it anywhere (the page, a part, an agent) reschedules it.
    runCatching { Reminders.sync(context, detail.app.id, detail.reminder.takeUnless { detail.app.paused }) }
  }

  /** The app changed through a tool: its figures change in place, and the screen keeps its variables. */
  private suspend fun changed(detail: MedraAppDetail) {
    show(detail, fresh = false)
    AppChanges.tell(AppChange(detail, id))
    runCatching { WidgetSync.push(context, detail) }
  }

  /** A tool a free-form part of the screen calls, under the person's grants (POST /apps/{id}/tools/{name}). */
  suspend fun callTool(name: String, args: JsonObject): ToolAnswer {
    val (answer, detail) = client.tool(id, name, args)
    if (detail != null) changed(detail)
    return answer
  }

  /** The person answered a question about one tool of the app's parts; the answer is kept with the app. */
  suspend fun grant(tool: String, allow: Boolean) {
    client.grant(id, tool, if (allow) "allow" else "deny")?.let { show(it, fresh = false) }
  }

  /** Forgets every answer the person gave this app, so each tool and host asks again. */
  fun forgetAnswers() {
    viewModelScope.launch {
      val tools = grantsOf(_state.value.detail?.raw ?: return@launch).keys
      var last: MedraAppDetail? = null
      for (t in tools) last = client.grant(id, t, null) ?: last
      last?.let { show(it, fresh = false) }
      _state.update { it.copy(notice = AppNotice(context.getString(R.string.app_forgot_answers))) }
    }
  }

  /** Turns the reminder on or off, or moves it, through the app's own data tool. */
  fun setReminder(change: Map<String, Any>) {
    viewModelScope.launch {
      val reminder = JsonObject(change.mapValues { (_, v) -> when (v) { is Boolean -> JsonPrimitive(v); is Number -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) } })
      val answer = callTool("app_data", JsonObject(mapOf("action" to JsonPrimitive("reminder"), "reminder" to reminder)))
      if (answer !is ToolAnswer.Done) _state.update { it.copy(notice = AppNotice(context.getString(R.string.app_unreachable), error = true)) }
    }
  }

  /** The person pressed a piece of the screen. */
  fun tap(statement: String) { session?.click(statement) }

  /** A button logged an entry. One at a time: a second press while the first is written is let go. */
  fun log(call: AppEntryCall) {
    // A live app has no entries: its screen is read, never logged to.
    if (_state.value.logging || _state.value.detail?.live != null) return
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
      if (ok) withContext(Dispatchers.IO) { LiveCache.forget(context, id) }
      if (ok) AppChanges.tell(AppChange(null, id, deleted = true))
      else _state.update { it.copy(notice = AppNotice(context.getString(R.string.app_unreachable), error = true)) }
      ok
    }

  fun clearNotice() = _state.update { it.copy(notice = null) }

  private suspend fun library(): Library =
    library ?: withContext(Dispatchers.IO) { Library.parse(context.assets.open("openui/library.json").bufferedReader().use { it.readText() }) }.also { library = it }
}
