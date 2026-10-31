package dev.medra.app.settings

/**
 * The Despertador's alarms on the phone (alarm/Alarms.kt, ui/alarms): how the rings the server plans are set and what the
 * screens show. The sound, vibration and snooze of a ring are [AlarmFallbackSettings]', shared with the fallback alarm.
 */
data class AlarmsSettings(
  /** How long the phone asks the server, when an alarm that rings only if the house did not confirm fires. No answer in time, it rings. */
  val pollTimeoutSeconds: Int = 3,
  /** How long, after asking a music app to play, the phone waits to hear music before it rings with the alarm sound instead. */
  val musicCheckSeconds: Int = 8,
  /** How many days ahead a fixed-time alarm is worked out on the phone when the server cannot be reached. */
  val localDaysAhead: Int = 8,
  /** The night line: how many hours before and after the next ring its track shows. */
  val nightTrackHoursBefore: Int = 12,
  /** The room one hour label of the night line takes, in dp: labels closer than this are left out. */
  val nightLabelDp: Float = 40f,
  /** The least room between two hour labels, in dp, so a night reads as the mockup: 22:00 01:00 04:00 07:00 10:00. */
  val nightLabelGapDp: Float = 20f,
  /** "dormirías…" shows only while the next ring is at most this many hours away. */
  val sleepShownHours: Int = 14,
  /** …and at least this many minutes away: "dormirías 0 h 02" says nothing. */
  val sleepShownMinMinutes: Int = 60,
  /** The offsets offered for something that happens when the alarm rings, in minutes from the alarm time. */
  val offsets: List<Int> = listOf(-60, -45, -30, -20, -15, -10, -5, 0, 5, 10),
  /** How many lines of norms an alarm card shows under its time. */
  val cardRuleLines: Int = 2,
)
