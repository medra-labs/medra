package dev.medra.app.widgets

import dev.medra.app.contract.Piece
import dev.medra.app.settings.WidgetSettings
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The one figure a small widget leads with. Glance draws RemoteViews, not OpenUI programs, so the pieces of an app's
 * `widget_program` that a widget can show are mapped here to a few shapes it knows; anything else falls back to a line.
 */
@Serializable
sealed interface Figure {
  /** A share from 0 to 1 as a ring, [label] inside it and [sub] under it. [score] colours it when it is not the share itself. */
  @Serializable @SerialName("ring") data class Ring(val value: Double, val label: String, val sub: String? = null, val score: Double? = null) : Figure

  @Serializable @SerialName("stat") data class Stat(val label: String, val value: String, val note: String? = null) : Figure

  @Serializable @SerialName("progress") data class Progress(val label: String, val value: Double) : Figure

  @Serializable @SerialName("words") data class Words(val text: String) : Figure
}

/** A button of the widget that logs an entry: its label and the statement of the program it presses. */
@Serializable data class WidgetButton(val label: String, val statement: String)

/**
 * What an app's widget shows, as it was when last read: kept on the phone, so a widget with no network still shows it.
 * [program] is the filled widget program, kept so a button can be pressed through the same OpenUI session as the app page.
 */
@Serializable
data class AppFace(
  val app: String,
  val name: String,
  val icon: String,
  val paused: Boolean = false,
  val figure: Figure? = null,
  /** A second figure in words, such as a streak ("Racha · 3 días"). */
  val extra: String? = null,
  /** The app's figures in one line, shown when the program gave nothing the widget can draw. */
  val line: String? = null,
  val button: WidgetButton? = null,
  val program: String? = null,
  val updatedAt: Long = 0,
  /** The last try to read it again failed: the widget keeps this snapshot and says when it is from. */
  val stale: Boolean = false,
  /**
   * A live app's line, in its language: when its screen was made ("Actualizado a las 09:00"), or that the last try
   * failed. It takes the place of the phone's own "Updated at" line.
   */
  val liveLine: String? = null,
  /** The template the app was made from, which picks its sector's widget template ([sectorOf]). */
  val template: String? = null,
  /** The one line under the figure, from the program's Text ("Faltan 750 ml"). */
  val text: String? = null,
  /** The week, from the program's Bars or Line. */
  val week: Week? = null,
  /** The next items still to do, from the program's Checklist. */
  val items: List<String> = emptyList(),
  /** The icon of the figure, from the program's Hero (the weather's sky). */
  val heroIcon: String? = null,
)

/** A week of values with their day labels, as a widget draws it: bars against [goal], a line, or tiles coloured by [scores]. */
@Serializable
data class Week(
  val values: List<Double>,
  val labels: List<String> = emptyList(),
  val goal: Double? = null,
  val max: Double? = null,
  val highlight: Int? = null,
  val scores: List<Double>? = null,
)

/** Whether a widget shows a small line under its figure: a live app always says when it is from. */
fun showsBottomLine(face: AppFace, now: Long, settings: WidgetSettings = WidgetSettings()): Boolean =
  face.liveLine != null || showsUpdatedAt(face.updatedAt, face.stale, now, settings)

/** What the day card widget shows: the card's icon, its title and one line. */
@Serializable
data class DayFace(
  val date: String,
  val icon: String = "sun",
  val title: String,
  val text: String? = null,
  val updatedAt: Long = 0,
  val stale: Boolean = false,
)

/** Every leaf of a screen, in reading order: groups, cards and details are opened. */
fun leaves(piece: Piece?): List<Piece> =
  when (piece) {
    null -> emptyList()
    is Piece.Group -> piece.children.flatMap(::leaves)
    is Piece.Card -> piece.children.flatMap(::leaves)
    is Piece.Detail -> piece.children.flatMap(::leaves)
    else -> listOf(piece)
  }

/**
 * Maps an app's widget screen to what a widget can draw: the first Ring, Progress, Stat or Metric is the figure; a Stat
 * after it is the extra line; the first Button is the button; a Text or Heading is the figure only when nothing else is.
 * With none of these the app's [line] (its summary) is what shows.
 */
fun appFace(
  app: String,
  name: String,
  icon: String,
  piece: Piece?,
  line: String?,
  program: String? = null,
  paused: Boolean = false,
  now: Long = 0,
  template: String? = null,
): AppFace {
  val all = leaves(piece)
  var figure: Figure? = null
  var extra: String? = null
  var button: WidgetButton? = null
  var text: String? = null
  var week: Week? = null
  var items: List<String> = emptyList()
  var hero: String? = null
  for (p in all) {
    when (p) {
      is Piece.Ring -> if (figure == null) figure = Figure.Ring(p.value.coerceIn(0.0, 1.0), p.label, p.sub, p.score)
      is Piece.Progress -> if (figure == null) figure = Figure.Progress(p.label, p.value.coerceIn(0.0, 1.0))
      is Piece.Metric -> if (figure == null) figure = Figure.Stat(p.label, listOfNotNull(p.value, p.unit).joinToString(" "), p.note) else if (extra == null) extra = "${p.label} · ${p.value}${p.unit?.let { " $it" }.orEmpty()}"
      is Piece.Stat -> if (figure == null) figure = Figure.Stat(p.label, p.value, p.note) else if (extra == null) extra = "${p.label} · ${p.value}"
      is Piece.Button -> if (button == null && p.id != null) button = WidgetButton(p.label, p.id)
      is Piece.Text -> if (text == null) text = p.text
      is Piece.Bars -> if (week == null) week = Week(p.values, p.labels.orEmpty(), p.goal, p.max, p.highlight, p.scores)
      is Piece.Line -> if (week == null) week = Week(p.values, p.labels.orEmpty())
      is Piece.Checklist -> if (items.isEmpty()) items = p.items.filter { it.done != true && it.text !in p.ticked.orEmpty() }.map { it.text }
      is Piece.Hero -> if (hero == null) hero = p.icon
      else -> Unit
    }
  }
  if (figure == null) {
    val words = all.firstNotNullOfOrNull { (it as? Piece.Text)?.text ?: (it as? Piece.Heading)?.text }
    if (words != null && line == null) { figure = Figure.Words(words); text = null }
  }
  return AppFace(app, name, icon, paused, figure, extra, line, button, program, updatedAt = now, template = template, text = text, week = week, items = items, heroIcon = hero)
}

/** The day card as one small line: a Hero gives its icon, title and text; otherwise the first heading and text there are. */
fun dayFace(date: String, piece: Piece?, now: Long = 0): DayFace? {
  val all = leaves(piece)
  all.firstNotNullOfOrNull { it as? Piece.Hero }?.let { return DayFace(date, it.icon, it.title, it.text?.let(::firstSentence), now) }
  val title = all.firstNotNullOfOrNull { (it as? Piece.Heading)?.text ?: (it as? Piece.Callout)?.title }
  val text = all.firstNotNullOfOrNull { (it as? Piece.Text)?.text ?: (it as? Piece.Callout)?.text }
  // With no heading, the first sentence of the text is the title and nothing goes under it.
  val shown = title ?: text?.let(::firstSentence) ?: return null
  return DayFace(date, "sun", shown, if (title != null) text?.let(::firstSentence) else null, now)
}

/** The first sentence of a text, so a long card still reads as one line on a widget. */
fun firstSentence(text: String): String {
  val t = text.trim()
  val end = Regex("[.!?](\\s|$)").find(t)?.range?.first ?: return t
  return t.substring(0, end + 1)
}

/**
 * Whether a widget shows the quiet "Updated at" line: once the last try failed, or once the snapshot is older than
 * [WidgetSettings.staleAfterIntervals] refreshes. A snapshot never read ([updatedAt] 0) has nothing to date.
 */
fun showsUpdatedAt(updatedAt: Long, stale: Boolean, now: Long, settings: WidgetSettings = WidgetSettings()): Boolean {
  if (updatedAt <= 0) return false
  if (stale) return true
  val limit = refreshIntervalMinutes(settings).toLong() * settings.staleAfterIntervals.coerceAtLeast(1) * 60_000L
  return now - updatedAt > limit
}

/** WorkManager runs periodic work at most every 15 minutes: a shorter setting is raised to that. */
const val MIN_PERIODIC_MINUTES = 15

fun refreshIntervalMinutes(settings: WidgetSettings): Int = settings.refreshMinutes.coerceAtLeast(MIN_PERIODIC_MINUTES)

/** What the background refresh should be, from how many widgets of each kind exist (on any launcher, Medra's included). */
sealed interface RefreshPlan {
  data object None : RefreshPlan

  data class Periodic(val minutes: Int) : RefreshPlan
}

/** The Ask widget has nothing to read, so only day card and app widgets keep a refresh going. */
fun refreshPlan(dayWidgets: Int, appWidgets: Int, settings: WidgetSettings = WidgetSettings()): RefreshPlan =
  if (dayWidgets + appWidgets <= 0) RefreshPlan.None else RefreshPlan.Periodic(refreshIntervalMinutes(settings))

/** Which apps the widgets show, from the widget-to-app map and the widgets that still exist. An app shown twice is read once. */
fun appsToRead(mapping: Map<Int, String>, alive: Set<Int>): Set<String> = mapping.filterKeys { it in alive }.values.toSortedSet()
