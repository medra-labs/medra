package dev.medra.app.ui.agents

import dev.medra.app.data.CardNeed
import dev.medra.app.data.DataField
import dev.medra.app.data.OnlyIfSaid
import dev.medra.app.data.Routine
import dev.medra.app.data.TryLast

/**
 * A routine as its card reads it (docs/PLATFORM.md, "Routines for many people", "The shape"): the four parts from the
 * server's words, what keeps it from being activated and what is only said, its status lines, its notes, and which buttons
 * it shows. Every routine's card goes through [cardOf], so the rule for each button lives in one place.
 */
data class CardView(
  /** "Cuándo": one line per thing that starts it. */
  val whenLines: List<String>,
  /** Which line of [whenLines] is the hour that can be changed in place, or null when none is. */
  val hourLine: Int?,
  /** "Solo si", or null without checks. */
  val onlyIf: OnlyIfSaid?,
  /** "Al terminar", or null when nothing goes back. */
  val restore: String?,
  /** What keeps it from being activated, each with its fix line. */
  val blockers: List<CardNeed>,
  /** What is said without blocking. */
  val warnings: List<CardNeed>,
  /** "En espera…", "Terminada", "Hasta el…", "Se hace en el móvil…": in that order, each once. */
  val status: List<String>,
  /** The notes a thinking agent's routine keeps, or null when it keeps none. */
  val notes: String?,
  /** The buttons it shows, in order. */
  val buttons: List<CardButton>,
  /** A newer version of its template, offered and never applied by itself. */
  val newer: Int?,
  /** What it fills, for a routine that fills an app; null otherwise. */
  val fill: FillView? = null,
)

/** When a routine that fills an app sends its notification (services wake/routines.py, `FillOptions.notify`). */
enum class FillNotify(val key: String) {
  Always("always"),
  Changed("changed"),
  Never("never");

  companion object {
    /** The mode a routine has. With none of its own it takes the server's `fill.notify_default`, which is `changed`. */
    fun of(key: String?): FillNotify = entries.firstOrNull { it.key == key } ?: Changed
  }
}

/** The lines a routine that fills an app shows: the app it writes in, what it reads first, and when it notifies. */
data class FillView(val app: String, val reads: List<String>, val notify: FillNotify, val onOpen: Boolean, val until: String?)

/** The body that changes how a routine fills its app; the rest of [fill] is kept as it was. */
fun fillBody(fill: dev.medra.app.data.RoutineFill): String =
  kotlinx.serialization.json.JsonObject(
    mapOf(
      "fill" to kotlinx.serialization.json.JsonObject(buildMap {
        put("on_open", kotlinx.serialization.json.JsonPrimitive(fill.onOpen))
        fill.notify?.let { put("notify", kotlinx.serialization.json.JsonPrimitive(it)) }
        put("important", kotlinx.serialization.json.JsonArray(fill.important.map { kotlinx.serialization.json.JsonPrimitive(it) }))
        fill.until?.let { put("until", kotlinx.serialization.json.JsonPrimitive(it)) }
      }),
    ),
  ).toString()

enum class CardButton { Activate, TryNow, TryLast, TakeTemplate }

/** The one function that reads a routine into its card. */
fun cardOf(routine: Routine): CardView {
  val hour = routine.schedule?.takeIf { it.kind == "day" || it.kind == "weekdays" }?.let { routine.triggers.size }?.takeIf { it < routine.whenSaid.size }
  val guarded = routine.onlyIfSaid != null || routine.plan?.rows?.any { it.onlyIf != null } == true
  val buttons = buildList {
    // A routine that is off (a proposal, a draft from an idea, one the person paused or that ended) is turned on by one button.
    if (routine.paused) add(CardButton.Activate)
    if (routine.plan != null) add(CardButton.TryNow)
    // "Probar con lo último" says whether its checks would have held; a routine without checks would always run.
    if (guarded && routine.plan != null) add(CardButton.TryLast)
    if (routine.templateNewer != null) add(CardButton.TakeTemplate)
  }
  return CardView(
    whenLines = routine.whenSaid,
    hourLine = hour,
    onlyIf = routine.onlyIfSaid,
    restore = routine.plan?.restore,
    blockers = routine.problems,
    warnings = routine.warnings,
    status = listOfNotNull(routine.statusSaid, routine.untilSaid, routine.onPhoneSaid).distinct(),
    notes = routine.notes.takeIf { it.isNotBlank() },
    buttons = buttons,
    newer = routine.templateNewer,
    fill = routine.fills?.takeIf { it.isNotBlank() }?.let { app ->
      FillView(app, routine.reads, FillNotify.of(routine.fill?.notify), routine.fill?.onOpen == true, routine.fill?.until)
    },
  )
}

/** Whether Activar can be tapped: only when nothing keeps the routine from running. */
fun CardView.canActivate(): Boolean = CardButton.Activate in buttons && blockers.isEmpty()

/** The editor's pause button shows only for a routine that runs: an off one has Activar instead. */
fun showsPause(routine: Routine): Boolean = !routine.paused

/**
 * Where a fix is made, by the server's `where` (wake/admit.py, NEEDS): a page of Android's settings, a screen of Medra, or
 * nowhere to jump to (null), when the fix line says it all.
 */
enum class FixPlace(val android: Boolean) {
  AppDetails(true),
  NotificationAccess(true),
  DndAccess(true),
  ExactAlarms(true),
  FullScreen(true),
  AppNotifications(true),
  Battery(true),
  HomeAssistant(false),
  Learning(false),
  Advanced(false),
}

fun fixPlaceOf(where: String?): FixPlace? =
  when (where) {
    "android" -> FixPlace.AppDetails
    "android_notifications" -> FixPlace.NotificationAccess
    "android_dnd" -> FixPlace.DndAccess
    "android_alarms" -> FixPlace.ExactAlarms
    "android_full_screen" -> FixPlace.FullScreen
    "android_post" -> FixPlace.AppNotifications
    "android_battery" -> FixPlace.Battery
    "home_assistant" -> FixPlace.HomeAssistant
    "signals" -> FixPlace.Learning
    "settings" -> FixPlace.Advanced
    else -> null
  }

/** What one step would have done with the last real start, by its index among the steps; empty before it is asked. */
fun wouldOf(tried: TryLast?): Map<Int, String> = tried?.steps?.associate { it.index to it.would }.orEmpty()

/** How Medra says why it proposed a routine: how often it was seen, and over what. */
data class OriginLine(val seen: Int, val of: Int, val period: String, val place: String?)

fun originLine(routine: Routine): OriginLine? = routine.origin?.takeIf { it.seen > 0 && it.of > 0 }?.let { OriginLine(it.seen, it.of, it.period, it.place) }

// --- texts with data ----------------------------------------------------------------------------------------------------

/** A text as the person reads it: each value it uses ([fields]) as its name in brackets, "Hasta las [hora de fin]". */
fun shownText(text: String, fields: List<DataField>): String = fields.fold(text) { t, f -> t.replace(f.token, bracket(f)) }

/** The text kept from what the person sees: each name in brackets back to its value. Nobody types the braces. */
fun keptText(shown: String, fields: List<DataField>): String = fields.fold(shown) { t, f -> t.replace(bracket(f), f.token) }

/** [shown] with [field] put in at [at] (the cursor), and where the cursor goes after it. */
fun withField(shown: String, at: Int, field: DataField): Pair<String, Int> {
  val i = at.coerceIn(0, shown.length)
  // A value never sticks to a word beside it: a space goes between them, on either side.
  val before = if (i > 0 && !shown[i - 1].isWhitespace()) " " else ""
  val after = if (i < shown.length && !shown[i].isWhitespace()) " " else ""
  val piece = before + bracket(field) + after
  return (shown.substring(0, i) + piece + shown.substring(i)) to (i + before.length + bracket(field).length)
}

private fun bracket(field: DataField): String = "[" + field.title + "]"
