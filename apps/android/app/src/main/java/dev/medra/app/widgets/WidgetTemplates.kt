package dev.medra.app.widgets

import dev.medra.app.settings.WidgetSettings

/**
 * The widget templates, one per sector of app, each laid out for small (2 by 2), medium (4 by 2) and large (4 by 4).
 *
 * A template says what a widget wants to show and how much each thing matters; [planWidget] fits it into the room the
 * widget has, the one function every sector and every size goes through. It never draws: it gives a [WidgetPlan] with
 * every text already at the size and number of lines at which it fits, which the Glance renderer draws as it is. So the
 * rules hold by construction and are tested over the whole table of sectors and sizes:
 * - everything starts at the left edge (a plan has no other alignment);
 * - nothing is cut with "…": a text takes the largest of Medra's sizes at which it fits, or a shorter form, and what
 *   still does not fit is left out whole, least important first;
 * - nothing runs past an edge: the parts of a column add up to no more than its height.
 */
enum class Sector { WATER, HABIT, MEDITATION, MOOD, WORKOUT, TRACKER, COUNTDOWN, CHECKLIST, WEATHER, PLAIN }

/** The sector of an app from its template id, as [WidgetSettings.sectors] maps them. A template not listed gets the plain one. */
fun sectorOf(template: String?, settings: WidgetSettings = WidgetSettings()): Sector =
  settings.sectors[template]?.let { name -> Sector.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } } ?: Sector.PLAIN

enum class WidgetSize { SMALL, MEDIUM, LARGE }

/**
 * Which of the three layouts a widget of [widthDp] by [heightDp] takes. A tall one is large whatever its width: the large
 * layout is one column, so a narrow tall widget shows its week under the figure instead of leaving the room empty.
 */
fun widgetSizeOf(widthDp: Float, heightDp: Float, settings: WidgetSettings = WidgetSettings()): WidgetSize = when {
  heightDp >= settings.tallFromDp -> WidgetSize.LARGE
  widthDp < settings.wideFromDp -> WidgetSize.SMALL
  else -> WidgetSize.MEDIUM
}

/** How a text lays out: its lines and height at a size and a width, and whether each of its words fits on a line. */
fun interface TextMeasure {
  fun measure(text: String, sp: Int, medium: Boolean, widthDp: Float): Measured
}

data class Measured(val lines: Int, val heightDp: Float, val wordsFit: Boolean)

enum class Ink { PRIMARY, SECONDARY }

/** A text that wants to show: its forms from the one it prefers to the shortest, the sizes it may take and its most lines. */
data class TextSpec(val forms: List<String>, val sizes: List<Int>, val maxLines: Int = 1, val medium: Boolean = false, val ink: Ink = Ink.PRIMARY) {
  constructor(text: String?, sizes: List<Int>, maxLines: Int = 1, medium: Boolean = false, ink: Ink = Ink.PRIMARY) : this(listOfNotNull(text), sizes, maxLines, medium, ink)
}

/** A text as it will be drawn: this form, at this size, on this many lines, in this much room. */
data class Fitted(val text: String, val sp: Int, val lines: Int, val heightDp: Float, val widthDp: Float, val medium: Boolean, val ink: Ink)

/** The first form that fits [widthDp] in at most its lines, at the largest size it can take, with no word broken. Null when none does. */
fun fitText(spec: TextSpec, widthDp: Float, measure: TextMeasure, capSp: Int = Int.MAX_VALUE): Fitted? {
  val sizes = spec.sizes.filter { it <= capSp }.ifEmpty { listOf(spec.sizes.min()) }
  // Each form first with its numbers kept with their units, then as it is, so a unit wraps before anything is lost.
  for (form in spec.forms.map { it.trim() }.filter { it.isNotEmpty() }.flatMap { listOf(keepUnits(it), it) }.distinct()) {
    for (sp in sizes.sortedDescending()) {
      val m = measure.measure(form, sp, spec.medium, widthDp)
      if (m.wordsFit && m.lines in 1..spec.maxLines) return Fitted(form, sp, m.lines, m.heightDp, widthDp, spec.medium, spec.ink)
    }
  }
  return null
}

/** A number stays on the line of the word after it ("2000 ml", "4 días"): the space between them does not break. */
internal fun keepUnits(text: String): String = text.replace(Regex("(\\d)[ ]+(?=\\p{L})"), "$1\u00A0")

/** A picture beside the key figure. */
sealed interface Visual {
  /** A glass of water filled to [share]; at the goal it takes the ok hue. */
  data class Glass(val share: Double) : Visual

  /** A ring of [share] in the better-or-worse colour of [score]. */
  data class Ring(val share: Double, val score: Double) : Visual

  /** A drawn face for a mood of [score] (0 worst, 1 best), or an empty one when there is none today. */
  data class Face(val score: Double?) : Visual

  /** An icon, such as the weather's sky. */
  data class Icon(val name: String) : Visual
}

/** A week as a picture under the figure. */
sealed interface Chart {
  val week: Week

  /** Bars with the goal marked and today in the strongest step of the hue. */
  data class Bars(override val week: Week) : Chart

  /** A line of the week, for a figure with no goal. */
  data class Spark(override val week: Week) : Chart

  /** One tile a day: filled when the day counts (a habit done, a mood logged), in the scale's colour when it has a score. */
  data class Tiles(override val week: Week) : Chart
}

/** One part of a column, as it will be drawn, with the height it takes. */
sealed interface Part {
  val heightDp: Float

  data class Figure(val visual: Visual?, val visualWidthDp: Float, val visualHeightDp: Float, val value: Fitted, val caption: Fitted?, val note: Fitted?) : Part {
    val textHeightDp: Float get() = value.heightDp + (caption?.heightDp ?: 0f) + (note?.heightDp ?: 0f)
    override val heightDp: Float get() = maxOf(visualHeightDp, textHeightDp)
  }

  data class Line(val text: Fitted) : Part {
    override val heightDp: Float get() = text.heightDp
  }

  /** One item of a list still to do, with its empty circle. */
  data class Item(val text: Fitted, val markDp: Float) : Part {
    override val heightDp: Float get() = maxOf(text.heightDp, markDp)
  }

  data class Picture(val chart: Chart, val widthDp: Float, override val heightDp: Float) : Part

  data class Bar(val share: Double, override val heightDp: Float) : Part

  data class Button(val label: Fitted, val statement: String, val padVerticalDp: Float) : Part {
    override val heightDp: Float get() = label.heightDp + 2 * padVerticalDp
  }
}

/** The header: the app's icon and name. */
data class Header(val icon: String, val name: Fitted, val iconDp: Float) {
  val heightDp: Float get() = maxOf(name.heightDp, iconDp)
}

data class PlannedColumn(val widthDp: Float, val heightDp: Float, val parts: List<Part>) {
  val usedDp: Float get() = parts.sumOf { it.heightDp.toDouble() }.toFloat()
}

/** A widget as it will be drawn: padding, header, columns side by side, and the quiet line at the bottom. */
data class WidgetPlan(
  val sector: Sector,
  val size: WidgetSize,
  val widthDp: Float,
  val heightDp: Float,
  val paddingDp: Float,
  val gapDp: Float,
  val header: Header?,
  val columns: List<PlannedColumn>,
  val footer: Fitted?,
  /** What was left out for lack of room, least important first: for the tests and for the log. */
  val dropped: List<String>,
) {
  val innerWidthDp: Float get() = widthDp - 2 * paddingDp
  val innerHeightDp: Float get() = heightDp - 2 * paddingDp

  /** Every text the plan draws, to check it fits. */
  fun texts(): List<Fitted> = listOfNotNull(header?.name, footer) + columns.flatMap { c ->
    c.parts.flatMap { p ->
      when (p) {
        is Part.Figure -> listOfNotNull(p.value, p.caption, p.note)
        is Part.Line -> listOf(p.text)
        is Part.Item -> listOf(p.text)
        is Part.Button -> listOf(p.label)
        else -> emptyList()
      }
    }
  }
}

/** The widget's padding for a corner of [radiusDp]: content sits evenly inside the rounded shape. */
fun paddingFor(radiusDp: Float, settings: WidgetSettings = WidgetSettings()): Float =
  (radiusDp * settings.paddingPerRadius).coerceIn(settings.paddingMinDp.toFloat(), settings.paddingMaxDp.toFloat())

// --- What each sector wants --------------------------------------------------------------------------------------------

/** One thing a template wants to show, with how much it matters: 0 always shows, higher numbers go first when room is short. */
private sealed interface Want {
  val priority: Int
  val name: String

  data class Figure(val visual: Visual?, val visualMinDp: Float, val visualMaxDp: Float, val aspect: Float, val value: TextSpec, val caption: TextSpec?, val note: TextSpec?, override val priority: Int = 0) : Want {
    override val name = "figure"
  }

  data class Line(val spec: TextSpec, override val priority: Int, override val name: String) : Want

  data class Item(val spec: TextSpec, override val priority: Int, override val name: String) : Want

  data class Picture(val chart: Chart, val minDp: Float, val maxDp: Float, override val priority: Int) : Want {
    override val name = "chart"
  }

  data class Bar(val share: Double, override val priority: Int) : Want {
    override val name = "bar"
  }

  data class Button(val label: String, val statement: String, override val priority: Int) : Want {
    override val name = "button"
  }
}

private val FIGURE = listOf(28, 20, 16)
private val FIGURE_SMALL = listOf(20, 16, 14)
private val READ = listOf(14, 12)
private val QUIET = listOf(12)

/** What a sector's template shows at a size, column by column, with what matters most first in each. */
private fun wants(face: AppFace, sector: Sector, size: WidgetSize, settings: WidgetSettings): List<List<Want>> {
  val f = face.figure
  val ring = f as? Figure.Ring
  val stat = f as? Figure.Stat
  val paused = face.paused
  val week = face.week
  val small = size == WidgetSize.SMALL
  val large = size == WidgetSize.LARGE
  val figureSizes = if (small) FIGURE_SMALL else FIGURE

  fun line(text: String?, priority: Int, name: String, lines: Int = 2, ink: Ink = Ink.SECONDARY, sizes: List<Int> = READ): Want? =
    text?.takeIf { it.isNotBlank() }?.let { Want.Line(TextSpec(it, sizes, lines, ink = ink), priority, name) }

  fun extra(priority: Int): Want? = line(face.extra, priority, "extra", lines = 2, sizes = READ)

  fun button(priority: Int): Want? = face.button?.takeIf { !paused }?.let { Want.Button(it.label, it.statement, priority) }

  fun chart(make: (Week) -> Chart, priority: Int, min: Float, max: Float): Want? = week?.takeIf { it.values.isNotEmpty() }?.let { Want.Picture(make(it), min, max, priority) }

  /** The key figure: a value with what it is and a note, and a picture beside it when the sector has one. */
  fun figure(visual: Visual?, min: Float, max: Float, aspect: Float = 1f, sizes: List<Int> = figureSizes): Want.Figure {
    val value = ring?.label ?: stat?.value ?: (f as? Figure.Progress)?.label ?: (f as? Figure.Words)?.text ?: face.line ?: face.name
    // A label that only repeats the app's name (a live app's Stat often does) leaves it to the header.
    val caption = (ring?.sub ?: stat?.label)?.takeUnless { it.trim().equals(face.name.trim(), ignoreCase = true) }
    val note = stat?.note
    return Want.Figure(
      visual, min, max, aspect,
      TextSpec(listOfNotNull(value, shortFigure(value)), sizes, maxLines = if (f is Figure.Words || (f == null && face.line != null)) 3 else 1, medium = true),
      caption?.let { TextSpec(it, READ, 2, ink = Ink.SECONDARY) },
      note?.let { TextSpec(it, QUIET, 2, ink = Ink.SECONDARY) },
    )
  }

  val share = ring?.value ?: (f as? Figure.Progress)?.value ?: 0.0
  val visualMin = settings.visualMinDp.toFloat()
  return when (sector) {
    Sector.WATER -> {
      val glass = figure(Visual.Glass(share), if (small) 28f else 40f, if (small) 44f else if (large) 72f else 56f, aspect = 1.35f)
      val left = line(face.text, 2, "left")
      when (size) {
        WidgetSize.SMALL -> listOf(listOfNotNull(glass, left, button(4)))
        WidgetSize.MEDIUM -> listOf(listOfNotNull(glass, left, extra(3)), listOfNotNull(chart(Chart::Bars, 2, 40f, 96f), button(1)))
        WidgetSize.LARGE -> listOf(listOfNotNull(glass, left, extra(3), chart(Chart::Bars, 2, 56f, 160f), button(1)))
      }
    }
    Sector.HABIT -> {
      val ringFigure = figure(Visual.Ring(share, ring?.score ?: share), if (small) visualMin else 44f, if (small) 52f else if (large) 88f else 64f)
      when (size) {
        WidgetSize.SMALL -> listOf(listOfNotNull(ringFigure, extra(2), button(3)))
        WidgetSize.MEDIUM -> listOf(listOfNotNull(ringFigure, extra(2)), listOfNotNull(chart(Chart::Tiles, 1, 28f, 44f), button(1)))
        WidgetSize.LARGE -> listOf(listOfNotNull(ringFigure, extra(2), chart(Chart::Tiles, 1, 36f, 56f), button(1)))
      }
    }
    Sector.MOOD -> {
      val logged = (ring?.value ?: 0.0) > 0
      val faceFigure = figure(Visual.Face(if (logged) ring?.score ?: 0.5 else null), if (small) visualMin else 44f, if (small) 52f else if (large) 88f else 64f)
      when (size) {
        WidgetSize.SMALL -> listOf(listOfNotNull(faceFigure, extra(2)))
        WidgetSize.MEDIUM -> listOf(listOfNotNull(faceFigure, extra(2)), listOfNotNull(chart(Chart::Tiles, 1, 28f, 44f)))
        WidgetSize.LARGE -> listOf(listOfNotNull(faceFigure, chart(Chart::Tiles, 1, 36f, 56f), extra(2)))
      }
    }
    Sector.MEDITATION, Sector.WORKOUT -> {
      val key = figure(null, 0f, 0f)
      val text = line(face.text, 2, "line")
      when (size) {
        WidgetSize.SMALL -> listOf(listOfNotNull(key, text, extra(3)))
        WidgetSize.MEDIUM -> listOf(listOfNotNull(key, text, extra(3)), listOfNotNull(chart(Chart::Bars, 1, 40f, 96f)))
        WidgetSize.LARGE -> listOf(listOfNotNull(key, text, extra(3), chart(Chart::Bars, 1, 56f, 160f)))
      }
    }
    Sector.TRACKER -> {
      val key = figure(null, 0f, 0f)
      val bar = ring?.let { Want.Bar(it.value, 3) }
      val text = line(face.text, 2, "line")
      when (size) {
        WidgetSize.SMALL -> listOf(listOfNotNull(key, bar, text))
        WidgetSize.MEDIUM -> listOf(listOfNotNull(key, bar, text), listOfNotNull(chart(Chart::Spark, 1, 40f, 96f)))
        WidgetSize.LARGE -> listOf(listOfNotNull(key, bar, text, chart(Chart::Spark, 1, 56f, 160f)))
      }
    }
    Sector.COUNTDOWN -> {
      val key = figure(null, 0f, 0f, sizes = FIGURE)
      val date = line(face.text, 1, "date", lines = 1, ink = Ink.PRIMARY)
      // The weeks and days in words ("5 semanas y 3 días") where there is room for them.
      when (size) {
        WidgetSize.SMALL -> listOf(listOfNotNull(key, date, Want.Bar(share, 2)))
        // The days left lead on their own; the date, the weeks and the time gone sit beside them.
        WidgetSize.MEDIUM -> listOf(listOf(key), listOfNotNull(date, extra(3), Want.Bar(share, 2)))
        WidgetSize.LARGE -> listOf(listOfNotNull(key, date, extra(3), Want.Bar(share, 2)))
      }
    }
    Sector.CHECKLIST -> {
      val key = figure(null, 0f, 0f)
      val items = face.items.mapIndexed { i, item -> Want.Item(TextSpec(item, READ, 2), 1 + i, "item ${i + 1}") }
      when (size) {
        WidgetSize.SMALL -> listOf(listOf(key) + items)
        WidgetSize.MEDIUM -> listOf(listOf(key), items)
        WidgetSize.LARGE -> listOf(listOf(key) + items)
      }
    }
    Sector.WEATHER -> {
      val sky = figure(Visual.Icon(face.heroIcon ?: face.icon), if (small) 28f else 36f, if (small) 40f else if (large) 64f else 48f)
      listOf(listOfNotNull(sky, extra(2)))
    }
    Sector.PLAIN -> {
      val key = figure(null, 0f, 0f)
      val text = line(face.text, 2, "line", lines = 3)
      when (size) {
        WidgetSize.SMALL -> listOf(listOfNotNull(key, extra(2), text, button(4)))
        WidgetSize.MEDIUM -> listOf(listOfNotNull(key, extra(2)), listOfNotNull(text, chart(Chart::Bars, 3, 40f, 96f), button(4)))
        WidgetSize.LARGE -> listOf(listOfNotNull(key, extra(2), text, chart(Chart::Bars, 3, 56f, 160f), button(4)))
      }
    }
  }
}

/**
 * A quiet line from its whole form to its shortest, so a narrow widget says as much as fits and never a cut one:
 * "No se pudo actualizar · Actualizado a las 14:05", "No se pudo actualizar · 14:05", "Actualizado a las 14:05",
 * "a las 14:05", "14:05".
 */
fun lineForms(line: String): List<String> {
  val whole = line.trim()
  val parts = whole.split(" · ")
  val last = parts.last()
  val time = Regex("\\d{1,2}[:.]\\d{2}").find(last)?.value
  val head = parts.dropLast(1).joinToString(" · ")
  return listOfNotNull(
    whole,
    if (head.isNotEmpty() && time != null) "$head · $time" else null,
    last,
    last.split(Regex("\\s+"), limit = 2).getOrNull(1),
    time,
  ).filter { it.isNotBlank() }.distinct()
}

/**
 * A count and its one word ("3 pendientes", "12 días") can stand as the count alone when the word does not fit; the
 * caption still says what it is. A unit ("ml", "kg") is never left out: a figure without it means nothing.
 */
internal fun shortFigure(value: String): String? = Regex("^([\\d.,]+)\\s+\\p{L}{4,}$").find(value.trim())?.groupValues?.get(1)

// --- Fitting -----------------------------------------------------------------------------------------------------------

private class Fit(val parts: List<Part>, val failed: Want?)

/** Fits a column's wants at their smallest; [failed] is the first one that cannot fit at all (its text is wider than the room). */
private fun fitColumn(wants: List<Want>, widthDp: Float, measure: TextMeasure, settings: WidgetSettings, cap: Int, level: Int): Fit {
  val parts = mutableListOf<Part>()
  for (w in wants) {
    val part = fitWant(w, widthDp, measure, settings, cap, grow = null, level = level) ?: return Fit(parts, w)
    parts += part
  }
  return Fit(parts, null)
}

/**
 * [level] gives up parts of the key figure when nothing else is left to give up: 1 leaves out its note, 2 its caption
 * too, 3 its picture too and lets the figure wrap to a second line, so that at least the figure itself shows.
 */
private fun fitWant(w: Want, widthDp: Float, measure: TextMeasure, settings: WidgetSettings, cap: Int, grow: Float?, level: Int = 0): Part? = when (w) {
  is Want.Figure -> {
    val visual = w.visual.takeIf { level < 3 }
    val vw = if (visual == null) 0f else (grow ?: w.visualMinDp)
    val textWidth = widthDp - if (visual == null) 0f else vw + settings.figureGapDp
    // As the last thing given up, the figure may take a second line.
    val value = fitText(if (level >= 3) w.value.copy(maxLines = maxOf(w.value.maxLines, 2)) else w.value, textWidth, measure, cap)
    value?.let { v ->
      val caption = w.caption?.takeIf { level < 2 }?.let { fitText(it, textWidth, measure) }
      val note = w.note?.takeIf { level < 1 }?.let { fitText(it, textWidth, measure) }
      Part.Figure(visual, vw, vw * w.aspect, v, caption, note)
    }
  }
  is Want.Line -> fitText(w.spec, widthDp, measure)?.let { Part.Line(it) }
  is Want.Item -> fitText(w.spec, widthDp - settings.itemMarkDp - settings.figureGapDp, measure)?.let { Part.Item(it, settings.itemMarkDp.toFloat()) }
  is Want.Picture -> Part.Picture(w.chart, widthDp, grow ?: w.minDp)
  is Want.Bar -> Part.Bar(w.share, settings.barDp.toFloat())
  is Want.Button -> fitText(TextSpec(w.label, listOf(14, 12), 1, medium = true), widthDp - 2 * settings.buttonPadHorizontalDp, measure)?.let { Part.Button(it, w.statement, settings.buttonPadVerticalDp.toFloat()) }
}

private fun height(parts: List<Part>, gap: Float): Float = parts.sumOf { it.heightDp.toDouble() }.toFloat() + gap * (parts.size - 1).coerceAtLeast(0)

/**
 * Lays out an app's widget for its room: the sector's template at the size the room makes it, with every text fitted.
 * [radiusDp] is the system's widget corner, which sets the padding.
 */
fun planWidget(face: AppFace, widthDp: Float, heightDp: Float, measure: TextMeasure, settings: WidgetSettings = WidgetSettings(), radiusDp: Float = settings.cornerDp.toFloat(), footer: List<String> = emptyList()): WidgetPlan {
  val sector = sectorOf(face.template, settings)
  val size = widgetSizeOf(widthDp, heightDp, settings)
  val pad = paddingFor(radiusDp, settings)
  val gap = settings.gapDp.toFloat()
  val innerW = widthDp - 2 * pad
  val innerH = heightDp - 2 * pad
  val columnsWanted = wants(face, sector, size, settings).filter { it.isNotEmpty() }
  val columnGap = settings.columnGapDp.toFloat()
  val colWidth = if (columnsWanted.size <= 1) innerW else (innerW - columnGap * (columnsWanted.size - 1)) / columnsWanted.size

  val iconDp = settings.headerIconDp.toFloat()
  val headerSpec = TextSpec(face.name, QUIET, maxLines = 2, medium = true, ink = Ink.SECONDARY)
  val footerSpec = TextSpec(footer, QUIET, maxLines = 1, ink = Ink.SECONDARY)

  // Least important first: the footer and header go only after everything of priority above them in a column. The key
  // figure first gets smaller, and only then gives up its note, its caption and its picture.
  for (level in 0..3) for (cap in listOf(28, 20, 16, 14, 12)) {
    var withHeader = true
    var withFooter = footer.isNotEmpty()
    val kept = columnsWanted.map { it.toMutableList() }
    val dropped = mutableListOf<String>()
    while (true) {
      val header = if (withHeader) fitText(headerSpec, innerW - iconDp - settings.headerGapDp, measure)?.let { Header(face.icon, it, iconDp) } else null
      val foot = if (withFooter) fitText(footerSpec, innerW, measure) else null
      val room = innerH - (header?.let { it.heightDp + gap } ?: 0f) - (foot?.let { it.heightDp + gap } ?: 0f)
      val fits = kept.map { fitColumn(it, colWidth, measure, settings, cap, level) }
      // A text too wide for its room at any size is left out whole, unless it is the key figure.
      val unfit = fits.withIndex().firstOrNull { it.value.failed != null }
      if (unfit != null) {
        val w = unfit.value.failed!!
        if (w.priority == 0) break
        kept[unfit.index].remove(w); dropped += w.name; continue
      }
      val over = fits.withIndex().filter { height(it.value.parts, gap) > room + 0.01f }
      if (over.isEmpty()) {
        val columns = kept.mapIndexed { i, wants -> PlannedColumn(colWidth, room, grow(wants, fits[i].parts, colWidth, room, gap, measure, settings, cap, level)) }
        return WidgetPlan(sector, size, widthDp, heightDp, pad, gap, header, columns, foot, dropped + List(level) { listOf("note", "caption", "picture")[it] })
      }
      // The least important thing goes: from a column that does not fit, or the header or the footer. On a tie the
      // column's goes first, so the name and the line that says how fresh it is stay longest.
      // At the figure's largest nothing goes; while it may still get smaller, only what matters least goes.
      val least = when {
        cap > settings.keepAllAboveSp -> Int.MAX_VALUE
        cap > settings.dropAllBelowSp -> settings.shrinkBeforeDropping
        else -> 1
      }
      val candidates = over.flatMap { o -> kept[o.index].filter { it.priority >= least }.map { w -> w.priority to { kept[o.index].remove(w); dropped += w.name } } } +
        listOfNotNull(
          if (withHeader && settings.headerPriority >= least) settings.headerPriority to { withHeader = false; dropped += "header" } else null,
          if (withFooter && settings.footerPriority >= least) settings.footerPriority to { withFooter = false; dropped += "footer" } else null,
        )
      val worst = candidates.maxByOrNull { it.first } ?: break
      worst.second()
    }
  }
  // Nothing fits even at the smallest size: the key figure alone, as small as it goes. The tests make sure no template comes here.
  val only = columnsWanted.firstOrNull()?.firstOrNull()
  val part = only?.let { fitWant(it, innerW, measure, settings, 12, null) }
  return WidgetPlan(sector, size, widthDp, heightDp, pad, gap, null, listOf(PlannedColumn(innerW, innerH, listOfNotNull(part))), null, listOf("everything"))
}

private fun keepsText(before: Part, after: Part): Boolean {
  if (before !is Part.Figure || after !is Part.Figure) return true
  return after.value.text == before.value.text && after.value.sp >= before.value.sp && after.value.lines <= before.value.lines &&
    after.caption?.lines == before.caption?.lines && after.note?.lines == before.note?.lines
}

/** With the room left, the picture beside the figure and then the chart grow toward their largest, keeping every text fitted. */
private fun grow(wants: List<Want>, parts: List<Part>, width: Float, room: Float, gap: Float, measure: TextMeasure, settings: WidgetSettings, cap: Int, level: Int): List<Part> {
  val out = parts.toMutableList()
  for (kind in listOf(Want.Figure::class, Want.Picture::class)) {
    for ((i, w) in wants.withIndex()) {
      if (!kind.isInstance(w)) continue
      val (min, max) = when (w) {
        // An empty week has nothing to show bigger.
        is Want.Picture -> if (w.chart.week.values.none { it > 0 }) continue else w.minDp to w.maxDp
        is Want.Figure -> if (w.visual == null || level >= 3) continue else w.visualMinDp to w.visualMaxDp
        else -> continue
      }
      var best = out[i]
      var size = max
      while (size > min) {
        val tried = fitWant(w, width, measure, settings, cap, grow = size, level = level)
        // A bigger picture is worth it only if the figure beside it keeps its words, its size and its caption.
        if (tried != null && keepsText(out[i], tried)) {
          val next = out.toMutableList().also { it[i] = tried }
          if (height(next, gap) <= room + 0.01f) { best = tried; break }
        }
        size -= 4f
      }
      out[i] = best
    }
  }
  return out
}
