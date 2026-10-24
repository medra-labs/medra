package dev.medra.app.settings

/**
 * The phone's alarm when the house did not wake the person (alarm/AlarmFallback.kt, docs/PLATFORM.md, "The phone as a dead
 * man's switch"). Whether it is on is the person's switch in Notificaciones; the grace after the wake time is the server's
 * (`alarm_clock.grace_minutes`).
 */
data class AlarmFallbackSettings(
  /** How long the phone asks the server, when the alarm fires, whether the night was verified. No answer in time, it rings. A broadcast has 10 s in all. */
  val pollTimeoutSeconds: Int = 3,
  /** The sound it rings with, as a URI. This one is the phone's own alarm sound. It is read when the alarm channel is first made. */
  val sound: String = "content://settings/system/alarm_alert",
  /** Whether it vibrates while it rings. */
  val vibrate: Boolean = true,
  /** The vibration while it rings, in milliseconds: wait, on, off, repeated. */
  val vibration: List<Long> = listOf(0L, 800L, 600L),
  /** How many minutes "Posponer" puts it off. */
  val snoozeMinutes: Int = 9,
)
