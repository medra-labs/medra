package dev.medra.app.ui.apps

import dev.medra.app.R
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

/**
 * What can be done to one of the person's apps from its icon's menu, wherever the icon is held (a page of the home, the
 * dock, the drawer): the app's page has no menu of its own (docs/DECISIONS.md, "Inside an app, Medra's chrome is the
 * iPhone's"). Putting the app on the home or taking it off is the hold's own button for that place ([dev.medra.app.ui.home.holdOf]).
 * [label] and [icon] are how each one shows.
 */
enum class AppAction(val label: Int, val icon: String) {
  Refresh(R.string.app_refresh, "refresh-cw"),
  AddWidget(R.string.add_widget_to_home, "layout-dashboard"),
  PinToPhone(R.string.add_to_phone_home, "smartphone"),
  Versions(R.string.app_versions, "history"),
  Duplicate(R.string.app_duplicate, "copy"),
  Pause(R.string.pause, "pause"),
  Resume(R.string.resume, "play"),
  ForgetAnswers(R.string.app_forget_answers, "lock"),
  Delete(R.string.app_delete, "trash-2"),
}

/** What the menu of an app's icon needs to know to choose its actions, from the server's list of apps. */
data class AppFacts(
  val live: Boolean = false,
  val paused: Boolean = false,
  /** Its widget can be put on the home from here (the menu does not already offer each of its widgets by name). */
  val canAddWidget: Boolean = false,
  /** A shortcut can be pinned on the phone's own launcher: Medra is not the launcher and the launcher takes them. */
  val canPinToPhone: Boolean = false,
  /** The person allowed this app's parts something (a host, a tool) that can be taken back. */
  val hasGrants: Boolean = false,
)

/**
 * The one place that decides what can be done to an app, for every kind of app (a note template, a canvas, a live screen,
 * paused or not) and every place its icon is held, so every surface lists the same: refreshing a live one, its widget, a
 * shortcut on the phone's launcher, its versions, a copy, pausing or resuming, forgetting what was allowed, and deleting it
 * (with its Undo), last.
 */
fun appActionsPlan(facts: AppFacts): List<AppAction> = listOfNotNull(
  AppAction.Refresh.takeIf { facts.live },
  AppAction.AddWidget.takeIf { facts.canAddWidget },
  AppAction.PinToPhone.takeIf { facts.canPinToPhone },
  // Every kind keeps its versions and can be copied.
  AppAction.Versions,
  AppAction.Duplicate,
  if (facts.paused) AppAction.Resume else AppAction.Pause,
  AppAction.ForgetAnswers.takeIf { facts.hasGrants },
  AppAction.Delete,
)

/** What the menu of [app]'s icon knows about it, from the server's list and what the home can do now. */
fun appFactsOf(app: MedraApp, canAddWidget: Boolean, canPinToPhone: Boolean): AppFacts =
  AppFacts(live = app.live, paused = app.paused, canAddWidget = canAddWidget, canPinToPhone = canPinToPhone, hasGrants = app.hasGrants)

/**
 * Whether an action opens the app's page to be done there: refreshing shows the screen being made (and may ask whether to
 * write it now), and the versions and a copy are panels over the page. The rest is done where the icon is, with a toast.
 */
fun appActionOpensPage(action: AppAction): Boolean = when (action) {
  AppAction.Refresh, AppAction.Versions, AppAction.Duplicate -> true
  AppAction.AddWidget, AppAction.PinToPhone, AppAction.Pause, AppAction.Resume, AppAction.ForgetAnswers, AppAction.Delete -> false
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
 * How an app's page sits in the window (docs/DECISIONS.md, "Inside an app, Medra's chrome is the iPhone's"). Medra adds
 * two things to an app, as an iPhone does: the home line at the bottom and the agent's face at the top. [header] is the old
 * bar with the icon, the name and the face, for a page that is not full screen; [floatingFace] puts the face alone over the
 * screen's top corner, a small button with no shadow. [contentUnderBars] lets the screen draw under the status bar and the
 * home line, padded so nothing of it is out of reach; [lineOverContent] draws the home line over the screen with no strip
 * of its own. [topFade] fades what scrolls up under the status bar and the face in the page's own tone (a page of pieces);
 * a screen the app paints itself (a sky) keeps its top in sight. [restsBelowControls] says that at scroll position 0
 * nothing of the screen sits under the face: a page of pieces starts below it, and a part that is the whole screen is told
 * the corner it takes ([faceCorner], the CSS variables `--medra-controls-start`, `-end` and `-height`) to keep its content
 * out of it or beside it.
 */
data class AppPageFrame(
  val header: Boolean,
  val floatingFace: Boolean,
  val contentUnderBars: Boolean,
  val lineOverContent: Boolean,
  val topFade: Boolean = false,
  val restsBelowControls: Boolean = false,
)

/**
 * The one rule for how every kind of app page is framed. With [AppsSettings.fullBleed] on, no page has a header: the face
 * floats in a corner, the screen goes edge to edge and the home line sits over it. A page the phone draws (the Despertador)
 * has its own header, which holds its title and its actions in that corner, so it keeps its room under the status bar and
 * no face floats over it; the home line still has no strip. Off, every other page has its header and the home line its
 * own strip under the screen.
 */
fun appPageFrame(kind: AppPageKind, settings: AppsSettings = AppsSettings()): AppPageFrame {
  if (!settings.fullBleed) return AppPageFrame(header = kind != AppPageKind.PhoneDrawn, floatingFace = false, contentUnderBars = false, lineOverContent = false)
  return when (kind) {
    AppPageKind.PhoneDrawn -> AppPageFrame(header = false, floatingFace = false, contentUnderBars = false, lineOverContent = true)
    AppPageKind.WholePart -> AppPageFrame(header = false, floatingFace = true, contentUnderBars = true, lineOverContent = true, restsBelowControls = true)
    else -> AppPageFrame(header = false, floatingFace = true, contentUnderBars = true, lineOverContent = true, topFade = true, restsBelowControls = true)
  }
}

/** The size, in dp, of the floating face's button: the smallest touch target. */
const val FACE_BUTTON_DP = 48

/** The corner the floating face takes over the screen, in dp: its width at the start or at the end, and its height. */
data class FaceCorner(val start: Float = 0f, val end: Float = 0f, val height: Float = 0f)

/**
 * The corner of the screen the floating face covers, for a page whose screen rests below it ([AppPageFrame.restsBelowControls]):
 * as wide as the face's button and its gap from the side, as tall as the button with its gap above and below, at the corner
 * [AppsSettings.floatingAtStart] says. Nothing anywhere else, and nothing for a page with no floating face.
 */
fun faceCorner(frame: AppPageFrame, settings: AppsSettings = AppsSettings()): FaceCorner {
  if (!frame.floatingFace || !frame.restsBelowControls) return FaceCorner()
  val width = (settings.floatingSideDp + FACE_BUTTON_DP).toFloat()
  val height = (settings.floatingTopDp * 2 + FACE_BUTTON_DP).toFloat()
  return if (settings.floatingAtStart) FaceCorner(start = width, height = height) else FaceCorner(end = width, height = height)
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
