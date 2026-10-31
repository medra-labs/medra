package dev.medra.app.ui.agents

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.medra.app.R
import dev.medra.app.data.EventRule
import dev.medra.app.data.Schedule
import dev.medra.app.data.Trigger
import dev.medra.app.data.Wake
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A moment in a line: "today 08:00", "yesterday 21:10", "tomorrow 08:00" or "6 Nov 08:00". */
@Composable
fun whenText(at: String?, today: LocalDate = LocalDate.now()): String {
  val t = dayTime(at, today) ?: return at.orEmpty()
  return when (t.day) {
    DayTime.Day.Today -> stringResource(R.string.when_today, t.time)
    DayTime.Day.Yesterday -> stringResource(R.string.when_yesterday, t.time)
    DayTime.Day.Tomorrow -> stringResource(R.string.when_tomorrow, t.time)
    DayTime.Day.Other -> stringResource(R.string.when_other, t.date.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())), t.time)
  }
}

@Composable
fun scheduleText(schedule: Schedule): String =
  when (schedule.kind) {
    "day" -> stringResource(R.string.routine_schedule_day, schedule.at.orEmpty())
    "weekdays" -> stringResource(R.string.routine_schedule_weekdays, schedule.at.orEmpty())
    "hours" -> stringResource(R.string.routine_schedule_hours, schedule.every ?: 1, schedule.start.orEmpty(), schedule.end.orEmpty())
    else -> cronWords(schedule.cron)?.let { w ->
      when (w.days) {
        ALL_DAYS -> stringResource(R.string.routine_schedule_day, w.at)
        WORK_DAYS -> stringResource(R.string.routine_schedule_weekdays, w.at)
        else -> {
          val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
          val names = w.days.sorted().joinToString(", ") { java.time.DayOfWeek.of(it).getDisplayName(java.time.format.TextStyle.SHORT, locale) }
          stringResource(R.string.routine_schedule_days, names, w.at)
        }
      }
    } ?: stringResource(R.string.routine_schedule_cron, schedule.cron.orEmpty())
  }

/** A cron a person can read: one time ([at], HH:MM) on some days of the week ([days], 1 for Monday to 7 for Sunday). */
data class CronWords(val at: String, val days: Set<Int>)

private val ALL_DAYS = (1..7).toSet()
private val WORK_DAYS = (1..5).toSet()

/**
 * [cron] in words when it is one minute and one hour on whole days ("30 6 * * 1-5"), with days of the week as `*`, a
 * list, ranges or both (0 and 7 are Sunday). Anything else (steps, several hours, a day of the month) is null, and the
 * cron is shown as it is.
 */
fun cronWords(cron: String?): CronWords? {
  val f = cron?.trim()?.split(Regex("\\s+")) ?: return null
  if (f.size != 5 || f[2] != "*" || f[3] != "*") return null
  val minute = f[0].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
  val hour = f[1].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
  val days = if (f[4] == "*") ALL_DAYS else f[4].split(',').flatMap { part ->
    val ends = part.split('-').map { it.toIntOrNull()?.takeIf { d -> d in 0..7 } ?: return null }
    when (ends.size) {
      1 -> listOf(ends[0])
      2 -> if (ends[0] <= ends[1]) (ends[0]..ends[1]).toList() else return null
      else -> return null
    }
  }.map { if (it == 0) 7 else it }.toSet()
  return CronWords(String.format(Locale.ROOT, "%02d:%02d", hour, minute), days)
}

@Composable
fun eventName(event: WakeEvent): String =
  when (event) {
    WakeEvent.NoteWritten -> stringResource(R.string.routine_event_note_written)
    WakeEvent.AppEntry -> stringResource(R.string.routine_event_app_entry)
    WakeEvent.ConversationEnded -> stringResource(R.string.routine_event_conversation_ended)
    WakeEvent.LiveAppRefreshed -> stringResource(R.string.routine_event_live_app_refreshed)
  }

@Composable
fun matchLabel(event: WakeEvent): String =
  when (event.matchKey) {
    "note" -> stringResource(R.string.routine_match_note)
    "agent" -> stringResource(R.string.routine_match_agent)
    else -> stringResource(R.string.routine_match_app)
  }

/** The events a routine listens to, in one line: "A note is written (Compra), An entry is added in an app". */
@Composable
fun eventsText(rules: List<EventRule>): String =
  rules.map { r ->
    val e = editable(r)
    if (e != null) eventName(e) + (r.match[e.matchKey]?.let { " ($it)" } ?: "") else keptName(r)
  }.joinToString(", ")

/** A rule the editor keeps as it is ([editable] is null), in a few words: what it listens to and what narrows it. */
@Composable
private fun keptName(rule: EventRule): String {
  val name = when (rule.kind) {
    "notification" -> stringResource(if (rule.routed) R.string.routine_event_notification_routed else R.string.routine_event_notification)
    "visit_ended" -> stringResource(R.string.routine_event_visit_ended)
    "alarm_plan_due" -> stringResource(R.string.routine_event_alarm_plan_due)
    else -> WakeEvent.of(rule.kind)?.let { eventName(it) } ?: rule.kind
  }
  return name + (rule.match.values.takeIf { it.isNotEmpty() }?.joinToString(", ", " (", ")") ?: "")
}

/** What woke it, in a few words. */
@Composable
fun triggerText(trigger: Trigger): String =
  when (trigger.kind) {
    "time" -> {
      val at = dayTime(trigger.slot, LocalDate.now())?.time ?: trigger.slot.orEmpty()
      if (trigger.missed > 0) pluralStringResource(R.plurals.wake_by_time_missed, trigger.missed, at, trigger.missed) else stringResource(R.string.wake_by_time, at)
    }
    "manual" -> stringResource(R.string.wake_by_hand)
    else -> {
      val d = trigger.detail
      when (WakeEvent.of(trigger.event)) {
        WakeEvent.NoteWritten -> d["note"]?.let { stringResource(R.string.wake_by_note_written, it) } ?: stringResource(R.string.wake_by_note_written_any)
        WakeEvent.AppEntry -> stringResource(R.string.wake_by_app_entry, d["app"].orEmpty())
        WakeEvent.ConversationEnded -> stringResource(R.string.wake_by_conversation_ended, d["agent"].orEmpty())
        WakeEvent.LiveAppRefreshed -> stringResource(R.string.wake_by_live_app_refreshed, d["app"].orEmpty())
        null ->
          if (trigger.event == "notification") stringResource(R.string.wake_by_notification, d["label"] ?: d["app"].orEmpty())
          else stringResource(R.string.wake_by_event, trigger.event.orEmpty())
      }
    }
  }

/** How it ended, or why it did not start. A finished run says what it said. */
@Composable
fun outcomeText(wake: Wake): String =
  when (wake.outcome) {
    "done" -> wake.summary?.takeIf { it.isNotBlank() } ?: stringResource(R.string.wake_done)
    "waiting" -> wake.question?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.wake_waiting, it) } ?: stringResource(R.string.wake_waiting_plain)
    "running" -> stringResource(R.string.wake_running)
    "error" -> stringResource(R.string.wake_error)
    "stopped" -> stringResource(R.string.wake_stopped)
    "interrupted" -> stringResource(R.string.wake_interrupted)
    else ->
      when (wake.reason) {
        "quiet" -> stringResource(R.string.wake_skipped_quiet)
        "cap" -> stringResource(R.string.wake_skipped_cap)
        "agent_paused" -> stringResource(R.string.wake_skipped_agent_paused)
        "still_running" -> stringResource(R.string.wake_skipped_still_running)
        "busy" -> stringResource(R.string.wake_skipped_busy)
        "missed" -> stringResource(R.string.wake_skipped_missed)
        "off" -> stringResource(R.string.wake_skipped_off)
        else -> stringResource(R.string.wake_skipped)
      }
  }
