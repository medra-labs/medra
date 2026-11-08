package dev.medra.app.phone

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import dev.medra.app.settings.HomeSettings
import dev.medra.app.widgets.MedraWidgetHost
import dev.medra.app.widgets.WidgetAsk
import dev.medra.app.widgets.spanFor
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The actions an agent can send about other apps' widgets (services/src/medra/tools/phone.py, `phone_home_widgets` and
 * `phone_home_add_widget`): look at what the apps offer, and put one on the home. Looking needs no screen; placing may make
 * Android ask the person, so it needs Medra in front ([PhoneAction.needsFront]).
 */
enum class WidgetKind(val wire: String) {
  List("home_widgets"),
  Add("home_add_widget");

  companion object {
    fun of(wire: String): WidgetKind? = entries.firstOrNull { it.wire == wire }
  }
}

/** One widget an app offers, as the agent is told of it. */
data class OfferedWidget(val app: String, val widget: String, val provider: android.content.ComponentName, val columns: Int, val rows: Int)

/** What a name asked for came to: the one widget, or why not (with the names that could be meant). */
sealed interface WidgetMatch {
  data class One(val widget: OfferedWidget) : WidgetMatch
  data class None(val candidates: List<String>) : WidgetMatch
  data class Several(val candidates: List<String>) : WidgetMatch
}

private fun fold(s: String): String = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

/**
 * The one rule for which widget an app's name (and a widget's, when it has several) means: apps are matched by the words in
 * their name, ignoring case and accents, and a name that is exactly one app's wins over others that only contain it. Several
 * apps or several widgets left is said with the names, never guessed.
 */
fun matchWidget(offered: List<OfferedWidget>, app: String, widget: String?): WidgetMatch {
  val wanted = fold(app).trim()
  val apps = offered.map { it.app }.distinct()
  val exact = apps.filter { fold(it) == wanted }
  val appHits = exact.ifEmpty { apps.filter { fold(it).contains(wanted) } }
  if (appHits.isEmpty()) return WidgetMatch.None(apps.take(8))
  if (appHits.size > 1) return WidgetMatch.Several(appHits)
  val own = offered.filter { it.app == appHits.single() }
  val named = widget?.trim().orEmpty()
  if (named.isEmpty()) return if (own.size == 1) WidgetMatch.One(own.single()) else WidgetMatch.Several(own.map { it.widget })
  val wantedWidget = fold(named)
  val exactWidget = own.filter { fold(it.widget) == wantedWidget }
  val hits = exactWidget.ifEmpty { own.filter { fold(it.widget).contains(wantedWidget) } }
  return when (hits.size) {
    0 -> WidgetMatch.None(own.map { it.widget })
    1 -> WidgetMatch.One(hits.single())
    else -> WidgetMatch.Several(hits.map { it.widget })
  }
}

/** Something that can put a widget on the home that is on screen, asking the person what Android asks. Null answer: nobody can. */
object WidgetRequests {
  @Volatile private var handler: (suspend (WidgetAsk) -> Boolean)? = null

  fun attach(h: suspend (WidgetAsk) -> Boolean) { handler = h }
  fun detach(h: suspend (WidgetAsk) -> Boolean) { if (handler === h) handler = null }

  /** True when the widget is on the home, false when the person did not finish, null when Medra's home is not on screen. */
  suspend fun place(ask: WidgetAsk): Boolean? = handler?.invoke(ask)
}

object WidgetActions {
  /** What the phone's apps offer: each with its size in cells, as the home would give it. Medra's own widgets are not listed here. */
  fun offered(context: Context): List<OfferedWidget> {
    val dm = context.resources.displayMetrics
    val pm = context.packageManager
    val settings = HomeSettings()
    return MedraWidgetHost.othersInstalled(context).map { info: AppWidgetProviderInfo ->
      val app = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(info.provider.packageName, 0)).toString() }.getOrDefault(info.provider.packageName)
      val cellsW = if (android.os.Build.VERSION.SDK_INT >= 31) info.targetCellWidth else 0
      val cellsH = if (android.os.Build.VERSION.SDK_INT >= 31) info.targetCellHeight else 0
      val span = spanFor(cellsW, cellsH, info.minWidth / dm.density, info.minHeight / dm.density, settings.widgets, settings.appColumns, settings.pageRows)
      OfferedWidget(app, info.loadLabel(pm).toString(), info.provider, span.columns, span.rows)
    }
  }

  suspend fun perform(context: Context, action: PhoneAction): PhoneResult {
    val kind = WidgetKind.of(action.kind) ?: return PhoneResult(false, PhoneResult.FAILED, error = "unknown action ${action.kind}")
    val app = (action.params["app"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val widget = (action.params["widget"] as? JsonPrimitive)?.contentOrNull
    val all = offered(context)
    return when (kind) {
      WidgetKind.List -> {
        val shown = if (app.isBlank()) all else all.filter { fold(it.app).contains(fold(app).trim()) }
        PhoneResult(true, result = JsonObject(mapOf("widgets" to JsonArray(shown.map { w ->
          JsonObject(mapOf("app" to JsonPrimitive(w.app), "widget" to JsonPrimitive(w.widget), "columns" to JsonPrimitive(w.columns), "rows" to JsonPrimitive(w.rows)))
        }))))
      }
      WidgetKind.Add -> when (val m = matchWidget(all, app, widget)) {
        is WidgetMatch.None -> PhoneResult(false, PhoneResult.NO_MATCH, name = widget ?: app, candidates = m.candidates)
        is WidgetMatch.Several -> PhoneResult(false, PhoneResult.SEVERAL, name = widget ?: app, candidates = m.candidates)
        is WidgetMatch.One -> {
          val placed = WidgetRequests.place(WidgetAsk(m.widget.provider, dev.medra.app.settings.WidgetSpan(m.widget.columns, m.widget.rows)))
          when (placed) {
            true -> PhoneResult(true, app = m.widget.app)
            false -> PhoneResult(false, "cancelled")
            null -> PhoneResult(false, PhoneResult.FAILED, error = "Medra's home is not on screen")
          }
        }
      }
    }
  }
}
