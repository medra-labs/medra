package dev.medra.app.ui.apps

import dev.medra.app.data.MedraApp
import dev.medra.app.data.MedraAppDetail
import dev.medra.app.settings.AppsSettings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The key a Medra app's piece is remembered by, so its page grows out of whatever was tapped to open it. */
fun appOriginKey(id: String): String = "app:$id"

/**
 * An app's figures as one line for a list, such as "1.5 L / 2 L" or "3 days left": the keys [AppsSettings.summaryKeys] names
 * for its template, joined, or the backend's own `line` when it sends one. Null when none of them is there.
 */
fun summaryLine(template: String, summary: JsonObject, settings: AppsSettings = AppsSettings()): String? {
  fun text(key: String) = (summary[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "-" }
  text("line")?.let { return it }
  val keys = settings.summaryKeys[template] ?: return null
  val parts = keys.mapNotNull(::text)
  if (parts.isEmpty()) return null
  return parts.joinToString(settings.summarySeparators[template] ?: settings.summarySeparator)
}

/**
 * An app's kind as said under its name, wherever that is (a row of the list, the app's own bar, an app card, a card in
 * the chat): its template's name, only when it adds something. It is null when it is empty, when the name already says it
 * (the water app called "Agua", "Tiempo en Vigo", "Meditar" for a meditation), or when the app kept its template's own
 * icon, which already shows the kind. A word of the name says the kind when the two share their first
 * [AppsSettings.kindStemLength] letters, accents and case aside, or are the same shorter word.
 */
fun kindLabel(app: MedraApp, settings: AppsSettings = AppsSettings()): String? {
  val kind = app.templateName.trim()
  if (kind.isEmpty()) return null
  if (app.templateIcon.isNotEmpty() && app.templateIcon == app.icon) return null
  val stem = settings.kindStemLength
  fun words(text: String) = java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
  fun same(a: String, b: String) = if (a.length >= stem && b.length >= stem) a.take(stem) == b.take(stem) else a == b
  val named = words(app.name)
  return kind.takeUnless { words(kind).any { k -> named.any { same(k, it) } } }
}

/** What can be done to an app from its page: the two in its header, and the rest in its "…" menu. */
enum class AppAction { Medra, More, Refresh, AddToHome, RemoveFromHome, AddWidget, PinToPhone, Versions, Duplicate, Pause, Resume, ForgetAnswers, Delete }

/** What the header of an app's page needs to know to choose its actions. */
data class AppHeaderFacts(
  /** The app's detail has been read, so Medra can open over it. */
  val loaded: Boolean,
  /** The app was deleted elsewhere while its page was open. */
  val gone: Boolean = false,
  val live: Boolean = false,
  val paused: Boolean = false,
  val onHome: Boolean = false,
  val canAddWidget: Boolean = false,
  val canPinToPhone: Boolean = false,
  /** The person allowed this app's parts something (a host, a tool) that can be taken back. */
  val hasGrants: Boolean = false,
)

/** The header's actions in sight, in order, and those of its "…" menu, in order. */
data class AppHeaderPlan(val bar: List<AppAction>, val menu: List<AppAction>)

/**
 * The one place that decides the actions of an app's header, for every kind of app (a note template, a canvas, a live
 * screen, paused or not). In sight there are only two, Medra to ask about the app and "…", so the name has the room;
 * refreshing, home, widget, its versions, a copy, pausing, what was allowed and deleting (with its Undo) are in the menu,
 * delete last.
 * A page that is still being read shows none, and an app deleted elsewhere offers nothing.
 */
fun appHeaderPlan(facts: AppHeaderFacts): AppHeaderPlan {
  if (!facts.loaded || facts.gone) return AppHeaderPlan(emptyList(), emptyList())
  val menu = listOfNotNull(
    AppAction.Refresh.takeIf { facts.live },
    if (facts.onHome) AppAction.RemoveFromHome else AppAction.AddToHome,
    AppAction.AddWidget.takeIf { facts.canAddWidget },
    AppAction.PinToPhone.takeIf { facts.canPinToPhone },
    // Every kind keeps its versions and can be copied.
    AppAction.Versions,
    AppAction.Duplicate,
    if (facts.paused) AppAction.Resume else AppAction.Pause,
    AppAction.ForgetAnswers.takeIf { facts.hasGrants },
    AppAction.Delete,
  )
  return AppHeaderPlan(listOf(AppAction.Medra, AppAction.More), menu)
}

/**
 * What a row of the list says under the app's name: a live app its figure, or its template while it has none; any other
 * app its template and its figures. A template named like the app (the water app called "Agua") is not said twice.
 * Null when nothing is left to say.
 */
fun rowSubline(row: AppRow): String? {
  val app = row.app
  val template = kindLabel(app)
  val parts = if (app.live) listOf(row.line ?: template) else listOf(template, row.line)
  return parts.filterNotNull().filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { null }
}

/** One app in the list of Agents & apps: the row the backend lists and, once its page was read, its line of figures. */
data class AppRow(val app: MedraApp, val line: String? = null)

/**
 * The rows for the list, in the backend's order: each app with the line from its latest detail. A detail of an app that is
 * no longer listed is dropped, and an app with no detail yet shows without a line rather than waiting for one.
 */
fun appRows(apps: List<MedraApp>, details: Map<String, MedraAppDetail>, settings: AppsSettings = AppsSettings()): List<AppRow> =
  apps.map { app -> AppRow(app, details[app.id]?.let { rowLine(it, null, settings) }) }

/** The list after one app changed in its page (paused, resumed, a new entry), without reading the whole list again. */
fun rowsAfter(rows: List<AppRow>, detail: MedraAppDetail, settings: AppsSettings = AppsSettings()): List<AppRow> =
  rows.map { if (it.app.id == detail.app.id) AppRow(detail.app, rowLine(detail, null, settings)) else it }
