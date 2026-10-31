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

/**
 * Every kind of page an app opens on. [WholePart] is a screen that is one full part (Tiempo's sky, a feed, a game);
 * [Pieces] a screen of catalogue pieces that scrolls (a note template, a live screen, a canvas); [Loading], [Gone] and
 * [Unreachable] are the page before or without a screen; [PhoneDrawn] is an app the phone draws itself (the Despertador).
 */
enum class AppPageKind { WholePart, Pieces, Loading, Gone, Unreachable, PhoneDrawn }

/**
 * How an app's page sits in the window. [header] is the old bar with the icon, the name, the face and "…";
 * [floatingActions] puts the face and "…" as two small buttons over the screen's top corner instead. [contentUnderBars]
 * lets the screen draw under the status bar and the three buttons, padded so nothing of it is out of reach; [barOverContent]
 * draws the three buttons over the screen with no band of their own. [scrimInTheme] says the gradient under them is the
 * page's own tone, nearly solid at the edge, so pieces that scroll by fade out under the buttons; otherwise it is a light
 * veil of black or white over a screen the app paints itself (a sky), which stays in sight. [restsBelowControls] says
 * that at scroll position 0 nothing of the screen sits under the floating face and "…": a page of pieces starts below
 * them, and a part that is the whole screen is told the corner they take (`--medra-controls-*`) to keep its content out
 * of it or beside it. [haloOverContent] keeps their soft halo, so they read over whatever scrolls under them.
 */
data class AppPageFrame(
  val header: Boolean,
  val floatingActions: Boolean,
  val contentUnderBars: Boolean,
  val barOverContent: Boolean,
  val scrimInTheme: Boolean = false,
  val restsBelowControls: Boolean = false,
  val haloOverContent: Boolean = false,
)

/**
 * The one rule for how every kind of app page is framed (docs/DECISIONS.md, "Every app is full screen"). With
 * [AppsSettings.fullBleed] on, no page has a header: the face and "…" float in a corner, the screen goes edge to edge and
 * the buttons sit over it. A page the phone draws keeps its own top and so its room, though the buttons still have no band.
 * Off, every page has its header and the buttons their strip.
 */
fun appPageFrame(kind: AppPageKind, settings: AppsSettings = AppsSettings()): AppPageFrame {
  if (!settings.fullBleed) return AppPageFrame(header = kind != AppPageKind.PhoneDrawn, floatingActions = false, contentUnderBars = false, barOverContent = false)
  return when (kind) {
    AppPageKind.PhoneDrawn -> AppPageFrame(header = false, floatingActions = false, contentUnderBars = false, barOverContent = true)
    AppPageKind.WholePart -> AppPageFrame(header = false, floatingActions = true, contentUnderBars = true, barOverContent = true, restsBelowControls = true, haloOverContent = true)
    else -> AppPageFrame(header = false, floatingActions = true, contentUnderBars = true, barOverContent = true, scrimInTheme = true, restsBelowControls = true, haloOverContent = true)
  }
}

/** The kind of page an app's state shows now, for [appPageFrame]. */
fun appPageKind(phoneDrawn: Boolean, wholePart: Boolean, hasScreen: Boolean, gone: Boolean, unreachable: Boolean): AppPageKind = when {
  phoneDrawn -> AppPageKind.PhoneDrawn
  gone -> AppPageKind.Gone
  wholePart -> AppPageKind.WholePart
  hasScreen -> AppPageKind.Pieces
  unreachable -> AppPageKind.Unreachable
  else -> AppPageKind.Loading
}

/**
 * Whether a strip of the screen reads as light, from its pixels (ARGB): the median of their luminance against
 * [AppsSettings.toneLightAbove], so a few icons drawn over the strip do not sway it. Null with no pixels.
 */
fun stripIsLight(pixels: IntArray, settings: AppsSettings = AppsSettings()): Boolean? {
  if (pixels.isEmpty()) return null
  fun channel(c: Int): Double { val v = c / 255.0; return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4) }
  val lum = pixels.map { p -> 0.2126 * channel((p shr 16) and 0xFF) + 0.7152 * channel((p shr 8) and 0xFF) + 0.0722 * channel(p and 0xFF) }.sorted()
  return lum[lum.size / 2] > settings.toneLightAbove
}
