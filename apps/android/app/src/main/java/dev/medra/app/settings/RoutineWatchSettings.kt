package dev.medra.app.settings

/**
 * How the phone watches what the routines ask (routines/RoutineWatch.kt, docs/PLATFORM.md "The phone watches only what is
 * asked"). What to watch comes from the server (`GET /routines/watch`); these say how often it is read and how a change
 * the phone heard waits when the server cannot be reached.
 */
data class RoutineWatchSettings(
  /** How often the list of what to watch is read again in the background, besides a push and the app's start. WorkManager does not go under 15. */
  val refreshMinutes: Int = 15,
  /** How many changes heard wait on the phone, at most, while the server cannot be reached. The oldest go first. */
  val pendingMax: Int = 200,
  /** How long one send of a change waits for the server, in seconds, before it waits for the network instead. */
  val sendTimeoutSeconds: Int = 10,
  /** How late Android may tell of arriving at or leaving a place, in seconds: later saves battery. */
  val geofenceResponsivenessSeconds: Int = 60,
  /** The most characters of a notification's title and text sent, when the server lets text go at all. */
  val textMaxChars: Int = 4000,
  /** The most characters of a notification's title and an app's name sent; the server takes 200. */
  val titleMaxChars: Int = 200,
)
