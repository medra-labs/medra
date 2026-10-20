package dev.medra.app.settings

/**
 * How the phone fetches and shows what agents send (docs/ANDROID.md, "Notifications from agents"). The phone asks the
 * server: often while Medra is in front, and with the background passes of the question watch while it is not. A push from
 * the person's own push server, when there is one, makes it ask at once.
 */
data class NoticeSettings(
  /** Whether what agents send is shown at all. Off, nothing is fetched. */
  val show: Boolean = true,
  /** How often the phone asks while Medra is in front. */
  val foregroundSeconds: Int = 60,
  /** How often a background pass asks while Medra is not in front. WorkManager does not go under 15 minutes reliably. */
  val backgroundMinutes: Int = 15,
  /** How many ids of notifications already shown the phone remembers, so one is never shown twice even if the server was not told. */
  val rememberShown: Int = 300,
  /** Whether the phone registers with a UnifiedPush distributor (such as ntfy) when the server has a push server set up. */
  val usePush: Boolean = true,
  /** How long the line that says "Silenced" stays after "Silenciar esto" was tapped. One that could not silence stays until dismissed. */
  val silencedSeconds: Int = 8,
)
