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

/** One app in the list of Agents & apps: the row the backend lists and, once its page was read, its line of figures. */
data class AppRow(val app: MedraApp, val line: String? = null)

/**
 * The rows for the list, in the backend's order: each app with the line from its latest detail. A detail of an app that is
 * no longer listed is dropped, and an app with no detail yet shows without a line rather than waiting for one.
 */
fun appRows(apps: List<MedraApp>, details: Map<String, MedraAppDetail>, settings: AppsSettings = AppsSettings()): List<AppRow> =
  apps.map { app -> AppRow(app, details[app.id]?.let { summaryLine(app.template, it.summary, settings) }) }

/** The list after one app changed in its page (paused, resumed, a new entry), without reading the whole list again. */
fun rowsAfter(rows: List<AppRow>, detail: MedraAppDetail, settings: AppsSettings = AppsSettings()): List<AppRow> =
  rows.map { if (it.app.id == detail.app.id) AppRow(detail.app, summaryLine(detail.app.template, detail.summary, settings)) else it }
