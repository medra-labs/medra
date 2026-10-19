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
): AppFace {
  val all = leaves(piece)
  var figure: Figure? = null
  var extra: String? = null
  var button: WidgetButton? = null
  for (p in all) {
    when (p) {
      is Piece.Ring -> if (figure == null) figure = Figure.Ring(p.value.coerceIn(0.0, 1.0), p.label, p.sub, p.score)
      // A glass or a habit's ring is the share it is filled to; on a widget it is drawn as the ring, coloured by how full.
      is Piece.Fill -> if (figure == null) figure = Figure.Ring(p.value.coerceIn(0.0, 1.0), p.label, p.sub)
      // A session or a set has no figure of its own: the screen's stats say how it went, and the widget opens the app.
      is Piece.Timer, is Piece.Sets -> Unit
      is Piece.Progress -> if (figure == null) figure = Figure.Progress(p.label, p.value.coerceIn(0.0, 1.0))
      is Piece.Metric -> if (figure == null) figure = Figure.Stat(p.label, listOfNotNull(p.value, p.unit).joinToString(" "), p.note) else if (extra == null) extra = "${p.label} · ${p.value}${p.unit?.let { " $it" }.orEmpty()}"
      is Piece.Stat -> if (figure == null) figure = Figure.Stat(p.label, p.value, p.note) else if (extra == null) extra = "${p.label} · ${p.value}"
      is Piece.Button -> if (button == null && p.id != null) button = WidgetButton(p.label, p.id)
      else -> Unit
    }
  }
  if (figure == null) {
    val words = all.firstNotNullOfOrNull { (it as? Piece.Text)?.text ?: (it as? Piece.Heading)?.text }
    if (words != null && line == null) figure = Figure.Words(words)
  }
  return AppFace(app, name, icon, paused, figure, extra, line, button, program, updatedAt = now)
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

/** The words inside a ring: its label when it says something the header does not ("2 / 5", "12 días") and is short. */
fun ringLabel(figure: Figure.Ring, name: String, maxChars: Int = 7): String? =
  figure.label.trim().takeIf { it.isNotEmpty() && !it.equals(name.trim(), ignoreCase = true) && it.length <= maxChars }

/**
 * How big a ring can be on a narrow widget [heightDp] tall, once the header, the ring's words, the extra line and the button
 * have their room: never more than [WidgetSettings.ringDp], never less than [WidgetSettings.ringMinDp].
 */
fun ringSizeDp(heightDp: Float, face: AppFace, settings: WidgetSettings = WidgetSettings(), wide: Boolean = false, updatedLine: Boolean = false): Int {
  if (wide) return settings.ringDp
  var room = heightDp - 24f - 20f // padding and the header
  if (updatedLine) room -= 16f
  if ((face.figure as? Figure.Ring)?.sub != null) room -= 22f
  if (face.extra != null) room -= 16f
  if (face.button != null && !face.paused) room -= 40f
  return room.toInt().coerceIn(settings.ringMinDp, settings.ringDp)
}
