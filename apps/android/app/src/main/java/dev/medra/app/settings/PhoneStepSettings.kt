package dev.medra.app.settings

/**
 * How the phone does a routine's steps (routines/PhoneStepRunner.kt, docs/PLATFORM.md "Steps on the phone"). What to do
 * comes from the server; these say how long the phone waits to read each one back and how answers wait for the network.
 */
data class PhoneStepSettings(
  /** How long the phone waits for a ring to sound before it answers that it did not, in seconds. */
  val ringReadSeconds: Int = 5,
  /** How long the phone waits for a notice to show among its notifications, in milliseconds. */
  val noticeReadMillis: Long = 1500,
  /** How long saying a text aloud may take before the phone answers that it did not end, in seconds. */
  val speakSeconds: Int = 120,
  /** How many answers wait on the phone, at most, while the server cannot be reached. The oldest go first. */
  val answersMax: Int = 50,
  /** How long one answer waits for the server, in seconds. */
  val sendTimeoutSeconds: Int = 10,
)
