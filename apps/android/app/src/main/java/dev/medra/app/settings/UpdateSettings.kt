package dev.medra.app.settings

/** How Medra updates itself from the person's own server (`GET /app/latest`), without a cable. */
data class UpdateSettings(
  val enabled: Boolean = true,
  /**
   * Besides when the app starts, how long after the last answer coming to the front asks again. Medra is often the home
   * screen and keeps running for days, so this is what lets a new build show up the same day.
   */
  val checkEveryMinutes: Int = 30,
  val latestPath: String = "/app/latest",
  val apkPath: String = "/app/latest.apk",
  /** How long the download may go without a byte before it fails. */
  val downloadReadTimeoutMillis: Int = 60_000,
)
