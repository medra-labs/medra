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
  /**
   * How many times the APK is asked for before the update fails. A download that broke off (mobile data, a tunnel that
   * dropped) is picked up where it stopped on the next try, so a cut costs only the bytes still missing.
   */
  val downloadAttempts: Int = 4,
  /** How long to wait after a cut before asking again, so a network that is switching has a moment to come back. */
  val downloadRetryDelayMillis: Long = 2_000,
)
