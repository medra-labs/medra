package dev.medra.app.widgets

import android.content.Context
import android.content.SharedPreferences
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import dev.medra.app.contract.Piece
import dev.medra.app.data.AppEntryCall
import dev.medra.app.data.AppRead
import dev.medra.app.data.DayCard
import dev.medra.app.data.DayCardClient
import dev.medra.app.data.DayCardResult
import dev.medra.app.data.MedraAppDetail
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiSessions
import dev.medra.app.settings.AppsSettings
import dev.medra.app.R
import dev.medra.app.ui.apps.LiveWords
import dev.medra.app.ui.apps.liveLine
import dev.medra.app.ui.apps.livePhase
import dev.medra.app.ui.apps.liveSummary
import dev.medra.app.ui.apps.summaryLine
import dev.openui.lang.Library
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * The snapshots the widgets draw, kept on the phone: one face per app shown on a widget, the day card's face, and which
 * app each app widget shows. A widget never asks the network itself; it draws what is here, so with no network it still
 * shows the last snapshot. [version] moves on every write, so a widget that is on screen draws again.
 */
object WidgetData {
  private const val PREFS = "medra_widgets"
  private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
  private val _version = MutableStateFlow(0)
  val version: StateFlow<Int> = _version

  private fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  fun appFor(context: Context, widgetId: Int): String? = prefs(context).getString("widget.$widgetId", null)

  fun mapping(context: Context): Map<Int, String> =
    prefs(context).all.mapNotNull { (k, v) -> if (k.startsWith("widget.") && v is String) k.removePrefix("widget.").toIntOrNull()?.let { it to v } else null }.toMap()

  fun setAppFor(context: Context, widgetId: Int, app: String) {
    prefs(context).edit().putString("widget.$widgetId", app).apply()
    _version.value++
  }

  fun forget(context: Context, widgetId: Int) {
    prefs(context).edit().remove("widget.$widgetId").apply()
    _version.value++
  }

  /** The app was deleted: its snapshot goes, and a widget that showed it asks for an app again. */
  fun forgetApp(context: Context, app: String) {
    val prefs = prefs(context)
    val edit = prefs.edit().remove("app.$app")
    prefs.all.forEach { (k, v) -> if (k.startsWith("widget.") && v == app) edit.remove(k) }
    edit.apply()
    _version.value++
  }

  /** Another app now has this id: the old one's snapshot goes, and the widget keeps its place for the new one. */
  fun forgetFace(context: Context, app: String) {
    prefs(context).edit().remove("app.$app").apply()
    _version.value++
  }

  fun face(context: Context, app: String): AppFace? = prefs(context).getString("app.$app", null)?.let { runCatching { json.decodeFromString(AppFace.serializer(), it) }.getOrNull() }

  fun putFace(context: Context, face: AppFace) {
    prefs(context).edit().putString("app.${face.app}", json.encodeToString(AppFace.serializer(), face)).apply()
    _version.value++
  }

  fun day(context: Context): DayFace? = prefs(context).getString("day", null)?.let { runCatching { json.decodeFromString(DayFace.serializer(), it) }.getOrNull() }

  fun putDay(context: Context, face: DayFace) {
    prefs(context).edit().putString("day", json.encodeToString(DayFace.serializer(), face)).apply()
    _version.value++
  }

  /** The try to read them again failed: the snapshots stay, marked as old. */
  fun markStale(context: Context, app: String? = null, day: Boolean = false) {
    if (app != null) face(context, app)?.takeIf { !it.stale }?.let { putFace(context, it.copy(stale = true)) }
    if (day) day(context)?.takeIf { !it.stale }?.let { putDay(context, it.copy(stale = true)) }
  }
}

/** Reads a widget program with the library in the app's assets, the same pipeline as an app's page. */
object WidgetPrograms {
  private var library: Library? = null
  private val lock = Mutex()

  suspend fun library(context: Context): Library =
    lock.withLock {
      library ?: withContext(Dispatchers.IO) { Library.parse(context.assets.open("openui/library.json").bufferedReader().use { it.readText() }) }.also { library = it }
    }

  suspend fun read(context: Context, program: String?): Piece? {
    if (program.isNullOrBlank()) return null
    val session = OpenUiSessions.open(library(context), null) { }
    session.push(program)
    session.end()
    return runCatching { OpenUiMapper.screen(session).piece }.getOrNull()
  }

  /** What pressing [statement] of the program logs, read through a session as the app page would. Null when it logs nothing. */
  suspend fun press(context: Context, program: String, statement: String): AppEntryCall? {
    var call: AppEntryCall? = null
    val session = OpenUiSessions.open(library(context), null, app = { call = it }) { }
    session.push(program)
    session.end()
    session.click(statement)
    return call
  }
}

/** Keeps the widgets' snapshots fresh: from what the app already has (after an entry, a new day card) or from the backend. */
object WidgetSync {
  suspend fun faceOf(context: Context, detail: MedraAppDetail, now: Long = System.currentTimeMillis()): AppFace {
    val piece = WidgetPrograms.read(context, detail.widgetProgram)
    val app = detail.app
    val live = detail.live
    if (live != null) {
      val words = LiveWords(context.getString(R.string.app_live_making), context.getString(R.string.app_live_failed_with), context.getString(R.string.app_live_failed))
      val face = appFace(app.id, app.name, app.icon, piece, liveSummary(detail), detail.widgetProgram, app.paused, now, app.template)
      // A live app has no entries, so its widget has no button even when its screen draws one.
      return face.copy(button = null, liveLine = liveLine(live, livePhase(live, making = false), words))
    }
    return appFace(app.id, app.name, app.icon, piece, summaryLine(app.template, detail.summary, AppsSettings()), detail.widgetProgram, app.paused, now, app.template)
  }

  /** The app changed in Medra (an entry, a pause): a widget that shows it draws the new figures now, with no network. */
  suspend fun push(context: Context, detail: MedraAppDetail) {
    if (detail.app.id !in WidgetData.mapping(context).values) return
    WidgetData.putFace(context, faceOf(context, detail))
    updateApps(context)
  }

  /** A new day card arrived in Medra. */
  suspend fun pushDay(context: Context, card: DayCard, piece: Piece?) {
    val face = dayFace(card.date, piece, System.currentTimeMillis()) ?: return
    WidgetData.putDay(context, face)
    runCatching { DayWidget().updateAll(context) }
  }

  suspend fun updateApps(context: Context) {
    runCatching { MedraAppWidget().updateAll(context) }
  }

  /** Reads everything the widgets show from the backend. A miss keeps the snapshot and marks it old; it never fails. */
  suspend fun refreshAll(context: Context) {
    val manager = GlanceAppWidgetManager(context)
    val days = runCatching { manager.getGlanceIds(DayWidget::class.java) }.getOrDefault(emptyList())
    if (days.isNotEmpty()) {
      when (val result = DayCardClient().today()) {
        is DayCardResult.Card -> {
          val piece = runCatching { WidgetPrograms.read(context, result.card.screen) }.getOrNull()
          dayFace(result.card.date, piece, System.currentTimeMillis())?.let { WidgetData.putDay(context, it) }
        }
        else -> WidgetData.markStale(context, day = true)
      }
      runCatching { DayWidget().updateAll(context) }
    }
    val alive = runCatching { manager.getGlanceIds(MedraAppWidget::class.java).map { manager.getAppWidgetId(it) }.toSet() }.getOrDefault(emptySet())
    val client = MedraAppsClient()
    for (app in appsToRead(WidgetData.mapping(context), alive)) {
      when (val read = client.read(app)) {
        is AppRead.Found -> { dev.medra.app.ui.apps.AppLocal.seen(context, read.detail.app); WidgetData.putFace(context, faceOf(context, read.detail)) }
        // Deleted: the widget asks for an app again, and nothing else of it stays on the phone.
        AppRead.Gone -> dev.medra.app.ui.apps.AppLocal.forget(context, app)
        AppRead.Unreachable -> WidgetData.markStale(context, app = app)
      }
    }
    if (alive.isNotEmpty()) updateApps(context)
  }
}
