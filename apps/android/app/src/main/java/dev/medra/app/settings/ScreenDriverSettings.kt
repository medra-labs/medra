package dev.medra.app.settings

/**
 * How the phone reads its own screen and acts on it for an agent (phone/screen/, docs/plans/phone-control.md). Whether an
 * agent may do it at all is the person's switch in Ajustes and the server's `phone_control`; these are how it is done.
 */
data class ScreenDriverSettings(
  /** How long the phone waits after a tap, a swipe or a key for the screen to settle before it reads it again. */
  val settleMillis: Long = 800,
  /** How far apart two reads after an action must agree for the screen to count as settled, in milliseconds. */
  val stableMillis: Long = 300,
  /** The most reads after an action while waiting for the screen to stop changing (a list still flinging). */
  val stableReads: Int = 6,
  /** The most elements a read gives back, top to bottom; the rest are left out and the read says so. */
  val maxElements: Int = 80,
  /** The smallest side an element may have and be listed, in pixels: a thinner one is a sliver no finger can tap. */
  val minSidePx: Int = 12,
  /** The longest text or hint of one element; a longer one is cut with an ellipsis. */
  val maxTextChars: Int = 120,
  /** How long the screen must be quiet before it is read, in milliseconds. */
  val idleMillis: Long = 300,
  /** How long a read waits for that quiet; a screen that never goes quiet (a blinking cursor) is read as it is then. */
  val idleTimeoutMillis: Long = 1_500,
  /** How many times a read is tried again when it comes back empty (a window changing as it is read). */
  val readRetries: Int = 2,
  /** How long a tap, a key or a swipe may take before it fails. */
  val actTimeoutMillis: Long = 5_000,
  /** How far a swipe goes, as a share of the screen's side along it. */
  val swipeShare: Float = 0.6f,
  /** How long a swipe's finger takes to move, in milliseconds. */
  val swipeMillis: Int = 300,
  /** The longest side of the picture a shot gives back, in pixels. */
  val shotMaxSide: Int = 480,
  /** The JPEG quality of a shot, from 1 to 100. */
  val shotQuality: Int = 60,
  /** How long binding Shizuku's shell service may take before the phone says it is not running. */
  val bindTimeoutMillis: Long = 5_000,
  /** The Shizuku app's package, to tell "not installed" from "not running". */
  val shizukuPackage: String = "moe.shizuku.privileged.api",
  /** Where the person gets Shizuku when it is not installed. */
  val shizukuDownloadUrl: String = "https://shizuku.rikka.app/download/",
  /** How long Parar refuses screen steps of the run it stopped when the run's end never reaches the phone, in milliseconds. */
  val haltMillis: Long = 60_000,
  /** Medra's own package: a copy adds a suffix (`.q`). Its screen is where a run starts, never the app a run is named by. */
  val ownPackage: String = "dev.medra.app",
  /** System screens that pass over the app for a moment (the notification shade): never the app a run is named by. */
  val passingPackages: List<String> = listOf("com.android.systemui"),
  /** How many steps of a run on the screen its block in the conversation shows before "Ver todo": the latest ones. */
  val runStepsShown: Int = 4,
  /** The width of a step's thumbnail in that block, in dp; its height follows the screen's shape. */
  val thumbWidthDp: Int = 22,
  /** The width of a thumbnail opened from the block, in dp. */
  val shotOpenWidthDp: Int = 280,
)
