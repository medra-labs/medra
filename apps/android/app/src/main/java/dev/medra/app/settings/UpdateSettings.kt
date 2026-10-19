package dev.medra.app.settings

/** How Medra updates itself from the person's own server (`GET /app/latest`), without a cable. */
data class UpdateSettings(
  val enabled: Boolean = true,
  /** Besides when the app starts, how often it asks whether there is a newer build while it is in use. */
  val checkEveryHours: Int = 24,
  val latestPath: String = "/app/latest",
  val apkPath: String = "/app/latest.apk",
  /** How long the download may go without a byte before it fails. */
  val downloadReadTimeoutMillis: Int = 60_000,
)
