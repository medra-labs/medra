package dev.medra.app.settings

/**
 * How the phone tells the person that a run waits for their answer while they are elsewhere (docs/ANDROID.md, "Questions
 * while away"). The phone follows the run's log while it works; once a question is shown it only looks now and then, to
 * take the notification away when the question was answered somewhere else.
 */
data class QuestionSettings(
  /** Whether a question waiting while the person is elsewhere posts a notification at all. */
  val notify: Boolean = true,
  /** How long one background pass follows a running turn's log before it hands over to the next pass. */
  val followMinutes: Int = 9,
  /** How soon the next background pass starts while a turn still works. */
  val nextPassSeconds: Int = 30,
  /** How often the background looks whether a question already shown was answered somewhere else. */
  val answeredCheckMinutes: Int = 15,
  /** Whether the phone asks for notification permission the first time a question shows in a conversation. */
  val askPermission: Boolean = true,
)
