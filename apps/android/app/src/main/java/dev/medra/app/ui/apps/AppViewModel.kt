package dev.medra.app.ui.apps

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.R
import dev.medra.app.data.AppEntryCall
import dev.medra.app.data.AppPageSource
import dev.medra.app.data.AppRead
import dev.medra.app.data.EntryOutcome
import dev.medra.app.data.LiveCache
import dev.medra.app.data.MedraApp
import dev.medra.app.data.RefreshOutcome
import dev.medra.app.data.AppVersion
import dev.medra.app.data.RestoreOutcome
import dev.medra.app.settings.RemovalKind
import dev.medra.app.ui.actions.Removals
import dev.medra.app.data.Reminder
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

/** What happened to an app: an agent or an offer made it, something about it changed, or it was deleted. */
enum class AppChangeKind { Made, Changed, Deleted }

/**
 * Something changed about one app, for the lists that show it (the home, its Add sheet and drawer, Agents & apps) to follow.
 * [app] is the app's page as it is now, when the one telling has it.
 */
data class AppChange(val app: MedraAppDetail?, val id: String, val kind: AppChangeKind = AppChangeKind.Changed) {
  val deleted: Boolean get() = kind == AppChangeKind.Deleted

  companion object {
    /** An agent made the app in a conversation, or the person made an offer: it is new to the phone. */
    fun made(app: MedraApp) = AppChange(null, app.id, AppChangeKind.Made)

    /** Something about the app changed: an entry, paused, a new screen, or another app under its id. */
    fun changed(id: String, detail: MedraAppDetail? = null) = AppChange(detail, id, AppChangeKind.Changed)

    /** The app is gone, deleted here or anywhere else. */
    fun deleted(id: String) = AppChange(null, id, AppChangeKind.Deleted)
  }
}

/**
 * The one place that says the agent-made apps changed. Every way an app is made, changed or deleted on the phone tells it:
 * the chat (an app event in a run's log, an offer made), an app's page, a widget's button, and [AppLocal] when the server's
 * list says an app is gone. The lists listen; nothing is kept. What happens on the server with no phone in the loop is caught
 * when the home comes to the front or the server can be reached again, which read the whole list.
 */
object AppChanges {
  private val flow = MutableSharedFlow<AppChange>(extraBufferCapacity = 16)
  val changes: SharedFlow<AppChange> = flow

  fun tell(change: AppChange) { flow.tryEmit(change) }
}

/** Where an app is drawn: its own page, or its widget on Medra's home. Each draws one of the app's programs. */
enum class AppSurface { Page, Widget }

/**
 * The program [surface] draws of an app: the page its screen; the widget its widget [widget]'s program (an app may have
 * several) when one was written for the app (by the app maker). A template's own widget program has none here: its
 * sector's snapshot template draws it.
 */
fun programOf(detail: MedraAppDetail, surface: AppSurface, widget: String = "main"): String? = when (surface) {
  AppSurface.Page -> detail.program
  AppSurface.Widget -> detail.widgetProgramOf(widget)
}

/** The question a refresh outside every routine's window asks: write it about now, or wait until [next] (as the server sent it). */
data class OutsideAsk(val next: String?)

/** A line under the screen saying what came of the last thing done, kept until the next. */
data class AppNotice(val text: String, val error: Boolean = false)

data class AppPageState(
  val detail: MedraAppDetail? = null,
  val screen: OpenUiScreen? = null,
  val loading: Boolean = true,
  /** The first read failed: the backend could not be reached. */
  val unreachable: Boolean = false,
  /** An entry is being written. */
  val logging: Boolean = false,
  val notice: AppNotice? = null,
  /** A live app's next screen is being made: the last one shows dimmed with a status line. */
  val making: Boolean = false,
  /** The server no longer has the app: it was deleted, here or elsewhere. Nothing of it is shown. */
  val gone: Boolean = false,
  /** The app's versions while its Versions panel is open, newest first; null until read. */
  val versions: List<AppVersion>? = null,
  /** The versions could not be read. */
  val versionsFailed: Boolean = false,
  /** The version being gone back to, while the server works. */
  val restoring: Int? = null,
  /** Who made each version, by agent id. */
  val agentNames: Map<String, String> = emptyMap(),
  /** Whether a copy takes the records unless the person says otherwise, as the server is set. */
  val copiesData: Boolean = false,
  /** A copy is being made. */
  val copying: Boolean = false,
  /** A refresh by hand of an app routines fill came outside its routines' windows: the person is asked whether to write it now. */
  val outside: OutsideAsk? = null,
) {
  val phase: LivePhase? get() = livePhase(detail?.live, making)
}

/**
 * What an app's page does on the phone besides asking the server: its words, the screen library, the last live screen
 * kept, the reminder's alarm, the widget's snapshot and what is kept of the app outside its page. [PhoneAppPageEnv] is
 * the phone's; a test gives its own.
 */
interface AppPageEnv {
  fun text(@StringRes id: Int): String
  suspend fun library(): Library
  suspend fun keptLive(id: String): MedraAppDetail?
  suspend fun keepLive(id: String, raw: String, detail: MedraAppDetail)
  fun reminder(id: String, reminder: Reminder?)
  suspend fun widget(detail: MedraAppDetail)
  /** The app is gone from the server: whatever the phone kept of it goes, except the page that found out. */
  fun gone(id: String)
  /** The server has [app]: a different app kept under its id before is forgotten. */
  fun seen(app: MedraApp)
}

/** The phone's [AppPageEnv]. [task] is the page's own task, left open when it finds out its app is gone. */
class PhoneAppPageEnv(private val context: Context, private val task: Int? = null) : AppPageEnv {
  private var library: Library? = null

  override fun text(id: Int): String = context.getString(id)

  override suspend fun library(): Library =
    library ?: withContext(Dispatchers.IO) { Library.parse(context.assets.open("openui/library.json").bufferedReader().use { it.readText() }) }.also { library = it }

  override suspend fun keptLive(id: String): MedraAppDetail? = withContext(Dispatchers.IO) { LiveCache.get(context, id) }

  override suspend fun keepLive(id: String, raw: String, detail: MedraAppDetail) = withContext(Dispatchers.IO) { LiveCache.put(context, id, raw, detail) }

  override fun reminder(id: String, reminder: Reminder?) { runCatching { Reminders.sync(context, id, reminder) } }

  override suspend fun widget(detail: MedraAppDetail) { runCatching { WidgetSync.push(context, detail) } }

  override fun gone(id: String) = AppLocal.forget(context, id, keepTask = task)

  override fun seen(app: MedraApp) = AppLocal.seen(context, app, keepTask = task)
}

/**
 * One app's page: its screen (the template's program, filled by the backend) drawn through the same OpenUI pipeline as the
 * chat's screens, and the entries its buttons log. A button whose context names the app posts its entry to the backend
 * instead of telling the model, and the screen is drawn again from the answer, so its figures change where they are.
 * The page belongs to the app's own task; every time it comes to the front ([shown]) the app is read again, so it is
 * always the app the server has now, never an earlier one kept under the same id.
 */
class AppViewModel(
  val id: String,
  private val settings: AppsSettings = AppsSettings(),
  private val source: AppPageSource,
  private val env: AppPageEnv,
  recovered: Flow<Unit> = Connection.shared().recovered,
  /** Where going back to a version is offered with Undo (ui/actions/Removals.kt). */
  private val removals: Removals = Removals.shared,
  /** Which of the app's programs this draws: its page's screen, or its widget on Medra's home. */
  val surface: AppSurface = AppSurface.Page,
  /** On the widget surface, which of the app's widgets this draws. */
  val widget: String = "main",
) : ViewModel() {
  private val _state = MutableStateFlow(AppPageState())
  val state: StateFlow<AppPageState> = _state

  private var session: Session? = null

  /**
   * Whether a widget drawn from this view model has shown its live drawing already. The view model outlives the widget's
   * place on the screen, so a widget that comes back into the composition (a page of the home scrolled to, the home left
   * and returned to) knows it has already settled and does not fade in from its stand-in again ([widgetEntry]).
   */
  @Volatile var widgetShown: Boolean = false

  /** What is done to the app on the server, the same from here as from its icon's menu. */
  private val commands = AppCommands(source, env)

  init {
    // The server can be reached again: a page that could not be read is read now, with no tap.
    viewModelScope.launch { recovered.collect { if (_state.value.unreachable || _state.value.detail == null) load() } }
  }

  /** The page came to the front: its app is read again, as the server has it now. */
  fun shown() = load()

  fun load() {
    viewModelScope.launch {
      // A live app opens on its last screen kept on the phone; when that one is due, the read below makes the next one
      // first, so it shows dimmed while it waits.
      if (_state.value.detail == null && settings.keepLastLiveScreen) {
        val kept = env.keptLive(id)
        if (kept != null) {
          show(kept, fresh = false)
          _state.update { it.copy(making = isDue(kept.live, Instant.now())) }
        }
      }
      // A widget drawn on the home only counts as the app being seen; opening the page may wake a routine that fills it.
      when (val read = if (surface == AppSurface.Widget) source.readWidget(id) else source.read(id)) {
        AppRead.Unreachable -> _state.update { it.copy(loading = false, making = false, unreachable = it.detail == null) }
        // Deleted, here or elsewhere: nothing of it stays on screen or on the phone.
        AppRead.Gone -> {
          session = null
          env.gone(id)
          _state.value = AppPageState(loading = false, gone = true)
        }
        is AppRead.Found -> {
          val detail = read.detail
          // Another app under the same id (the one shown was deleted and a new one made): it starts from nothing.
          val shownBefore = _state.value.detail?.app
          val same = shownBefore?.incarnation == detail.app.incarnation
          if (shownBefore != null && !same) {
            session = null
            _state.value = AppPageState()
          }
          env.seen(detail.app)
          keep(detail, read.raw)
          show(detail, fresh = !same)
          _state.update { it.copy(loading = false, making = false, unreachable = false, gone = false) }
        }
      }
    }
  }

  private suspend fun keep(detail: MedraAppDetail, raw: String) {
    if (settings.keepLastLiveScreen && detail.live != null) env.keepLive(id, raw, detail)
  }

  /**
   * Makes a live app's screen again now, and says what came of it for the button that asked. While it works the screen
   * shows dimmed; on a refusal (too soon) or a miss it is left as it was.
   */
  fun refresh(outside: Boolean = false): Deferred<RefreshOutcome> =
    viewModelScope.async {
      _state.update { it.copy(making = true, outside = null) }
      val (outcome, raw) = source.refresh(id, outside)
      if (outcome is RefreshOutcome.Made) {
        if (raw != null) keep(outcome.detail, raw)
        show(outcome.detail, fresh = false)
        AppChanges.tell(AppChange.changed(id, outcome.detail))
        env.widget(outcome.detail)
      }
      _state.update { it.copy(making = false) }
      outcome
    }

  /**
   * Refreshes from the header's menu: while the screen is made the line above it says so, and the line under the screen
   * then says what happened ("Actualizado", how long to wait, no connection).
   */
  fun refreshAndSay(outside: Boolean = false) {
    viewModelScope.launch {
      val notice = when (val outcome = refresh(outside).await()) {
        is RefreshOutcome.Made -> AppNotice(env.text(R.string.app_refreshed))
        is RefreshOutcome.TooSoon -> AppNotice(env.text(R.string.app_refresh_wait).format(outcome.seconds))
        // Writing it now would be about another time: the page asks the person first (refreshAndSay(outside = true)).
        is RefreshOutcome.OutsideWindow -> { _state.update { it.copy(outside = OutsideAsk(outcome.next)) }; null }
        RefreshOutcome.Unreachable -> AppNotice(env.text(R.string.app_refresh_unreachable), error = true)
        RefreshOutcome.Failed -> AppNotice(env.text(R.string.app_refresh_failed), error = true)
      }
      if (notice != null) _state.update { it.copy(notice = notice) }
    }
  }

  /** The person said not to write it now: the question goes. */
  fun keepAsIs() = _state.update { it.copy(outside = null) }

  /** The screen is read again from the program. After an entry its values start over, so the field is empty for the next. */
  private suspend fun show(detail: MedraAppDetail, fresh: Boolean) {
    val lib = env.library()
    val next = OpenUiSessions.open(lib, session, fresh = fresh, app = ::log) { /* An app's screen never talks to the model. */ }
    next.push(programOf(detail, surface, widget).orEmpty())
    next.end()
    session = next
    _state.update { it.copy(detail = detail, screen = OpenUiMapper.screen(next)) }
    // The reminder follows what the backend says, so changing it anywhere (the page, a part, an agent) reschedules it.
    // The page keeps it; a widget only draws.
    if (surface == AppSurface.Page) env.reminder(detail.app.id, detail.reminder.takeUnless { detail.app.paused })
  }

  /** The app changed through a tool: its figures change in place, and the screen keeps its variables. */
  private suspend fun changed(detail: MedraAppDetail) {
    show(detail, fresh = false)
    AppChanges.tell(AppChange.changed(id, detail))
    env.widget(detail)
  }

  /** A tool a free-form part of the screen calls, under the person's grants (POST /apps/{id}/tools/{name}). */
  suspend fun callTool(name: String, args: JsonObject): ToolAnswer {
    val (answer, detail) = source.tool(id, name, args)
    if (detail != null) changed(detail)
    return answer
  }

  /** The person answered a question about one tool of the app's parts; the answer is kept with the app. */
  suspend fun grant(tool: String, allow: Boolean) {
    source.grant(id, tool, if (allow) "allow" else "deny")?.let { show(it, fresh = false) }
  }

  /** The name of the person's app [other], for a question about reading its data. */
  suspend fun appName(other: String): String? = source.appName(other)

  /** What the server says of a capability of the phone for this app's parts, read at each call. */
  suspend fun capability(cap: String): dev.medra.app.phone.CapGrant? = source.capability(id, cap)

  /** Forgets every answer the person gave this app, so each tool and host asks again. */
  fun forgetAnswers() {
    viewModelScope.launch {
      val known = _state.value.detail ?: return@launch
      val outcome = commands.forgetAnswers(id, known)
      outcome.detail?.let { show(it, fresh = false) }
      _state.update { it.copy(notice = if (outcome.ok) AppNotice(env.text(R.string.app_forgot_answers)) else AppNotice(env.text(R.string.app_unreachable), error = true)) }
    }
  }

  /** Turns the reminder on or off, or moves it, through the app's own data tool. */
  fun setReminder(change: Map<String, Any>) {
    viewModelScope.launch {
      val reminder = JsonObject(change.mapValues { (_, v) -> when (v) { is Boolean -> JsonPrimitive(v); is Number -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) } })
      val answer = callTool("app_data", JsonObject(mapOf("action" to JsonPrimitive("reminder"), "reminder" to reminder)))
      if (answer !is ToolAnswer.Done) _state.update { it.copy(notice = AppNotice(env.text(R.string.app_unreachable), error = true)) }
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
      val outcome = source.entry(call.copy(app = id))
      when (outcome) {
        is EntryOutcome.Logged -> {
          show(outcome.detail, fresh = true)
          _state.update { it.copy(logging = false, notice = AppNotice(env.text(R.string.app_logged))) }
          AppChanges.tell(AppChange.changed(id, outcome.detail))
          // A widget that shows this app draws the new figures now, from this answer, without waiting for its refresh.
          env.widget(outcome.detail)
        }
        is EntryOutcome.Refused -> _state.update { it.copy(logging = false, notice = AppNotice(env.text(if (outcome.paused) R.string.app_paused_refuses else R.string.app_not_logged), error = true)) }
        EntryOutcome.Unreachable -> _state.update { it.copy(logging = false, notice = AppNotice(env.text(R.string.app_unreachable), error = true)) }
      }
    }
  }

  /** Pauses the app (it keeps everything and takes no new entries) or resumes it. */
  fun setPaused(paused: Boolean) {
    viewModelScope.launch {
      val outcome = commands.setPaused(id, paused)
      outcome.detail?.let { show(it, fresh = false) }
      _state.update { it.copy(notice = if (outcome.ok) AppNotice(env.text(if (paused) R.string.app_paused_notice else R.string.app_resumed_notice)) else AppNotice(env.text(R.string.app_unreachable), error = true)) }
    }
  }

  /**
   * Deletes the app and says whether it worked, for the button that asked. The note stays; everything the phone kept of the
   * app goes (its home icon, widget, reminder, shortcuts and any other task of it).
   */
  fun delete(): Deferred<Boolean> =
    viewModelScope.async {
      val ok = commands.delete(id)
      if (!ok) _state.update { it.copy(notice = AppNotice(env.text(R.string.app_unreachable), error = true)) }
      ok
    }

  /**
   * Deletes the app for good once its Undo is over (ui/actions/Removals.kt). It runs after the page has closed, so it
   * touches nothing of the page: the server, and what the phone kept of the app.
   */
  suspend fun deleteForGood(): Boolean = commands.delete(id)

  fun clearNotice() = _state.update { it.copy(notice = null) }

  /** The Versions panel opened: the app's versions are read, and who made them. */
  fun loadVersions() {
    viewModelScope.launch {
      _state.update { it.copy(versionsFailed = false) }
      val versions = source.versions(id)
      _state.update { it.copy(versions = versions ?: it.versions, versionsFailed = versions == null) }
      if (versions != null && versions.any { v -> v.by == "agent" }) {
        val names = source.agentNames()
        _state.update { it.copy(agentNames = names) }
      }
    }
  }

  /**
   * Takes the app back to version [n]. The page shows it at once, and a toast says so with Undo, which takes it to the
   * version it showed before. Both are versions of their own, and neither touches the data.
   */
  fun restore(n: Int) {
    if (_state.value.restoring != null) return
    val before = _state.value.versions?.firstOrNull { it.current }?.n
    viewModelScope.launch {
      _state.update { it.copy(restoring = n) }
      val done = backTo(n)
      _state.update { it.copy(restoring = null) }
      // Going back to how it already looks changes nothing and adds no version: it says so, with nothing to undo.
      val now = _state.value.versions?.firstOrNull { it.current }?.n
      if (done && before != null && now == before) {
        _state.update { it.copy(notice = AppNotice(env.text(R.string.app_restore_same).format(_state.value.detail?.app?.name.orEmpty()))) }
        return@launch
      }
      if (done && before != null) {
        val name = _state.value.detail?.app?.name.orEmpty()
        val plan = dev.medra.app.ui.actions.removalPlan(RemovalKind.AppRestored)
        removals.made(RemovalKind.AppRestored, env.text(plan.words).format(name), plan.detail?.let(env::text)) { backTo(before) }
      }
    }
  }

  /** Goes back to version [n] and shows it, with the list of versions as it is now. False when the server did not. */
  private suspend fun backTo(n: Int): Boolean =
    when (val outcome = source.restore(id, n)) {
      is RestoreOutcome.Restored -> {
        changed(outcome.detail)
        if (_state.value.versions != null) source.versions(id)?.let { v -> _state.update { it.copy(versions = v) } }
        true
      }
      is RestoreOutcome.Refused -> { _state.update { it.copy(notice = AppNotice(outcome.message ?: env.text(R.string.app_restore_failed), error = true)) }; false }
      RestoreOutcome.Unreachable -> { _state.update { it.copy(notice = AppNotice(env.text(R.string.app_unreachable), error = true)) }; false }
    }

  /** The Duplicate panel opened: whether a copy takes the records unless the person says otherwise. */
  fun loadCopyDefault() {
    viewModelScope.launch { source.copiesData()?.let { d -> _state.update { it.copy(copiesData = d) } } }
  }

  /** Makes a copy of the app, with its records when [data]; [opened] gets the copy, for the page to open it. */
  fun duplicate(data: Boolean, language: String?, opened: (MedraApp) -> Unit) {
    if (_state.value.copying) return
    viewModelScope.launch {
      _state.update { it.copy(copying = true) }
      val copy = source.copy(id, data, language)
      _state.update { it.copy(copying = false, notice = if (copy == null) AppNotice(env.text(R.string.app_copy_failed), error = true) else it.notice) }
      if (copy != null) {
        AppChanges.tell(AppChange.made(copy.app))
        opened(copy.app)
      }
    }
  }

  /**
   * Medra, opened from the app, logged or changed something: the app is read again and its figures (or its new screen)
   * change where they are, and its widget and the lists that show it follow.
   */
  fun agentChanged() {
    viewModelScope.launch {
      val read = source.read(id) as? AppRead.Found ?: return@launch
      keep(read.detail, read.raw)
      changed(read.detail)
    }
  }

  companion object {
    /** The page of the app [id] on the phone, talking to the person's server. [task] is the page's own task. */
    fun create(context: Context, id: String, settings: AppsSettings, task: Int? = null): AppViewModel =
      AppViewModel(id, settings, MedraAppsClient(options = settings), PhoneAppPageEnv(context.applicationContext, task))

    /** The widget of the app [id] on Medra's home: the same app, read and pressed as its page does, drawing its widget program. */
    fun widget(context: Context, id: String, settings: AppsSettings, widget: String = "main"): AppViewModel =
      AppViewModel(id, settings, MedraAppsClient(options = settings), PhoneAppPageEnv(context.applicationContext), surface = AppSurface.Widget, widget = widget)
  }
}
