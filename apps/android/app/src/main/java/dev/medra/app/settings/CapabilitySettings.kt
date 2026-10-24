package dev.medra.app.settings

/**
 * How the phone does what its small models do for apps and agents (phone/Capabilities.kt). What each capability does for
 * the person (on or off, the voice's language and speed, how much text) is the server's `capabilities.<id>`, sent with
 * every call; these are how the phone itself waits and what it takes.
 */
data class CapabilitySettings(
  /** The largest picture a part may hand `medra.ocr` as a data: address, decoded. */
  val maxImageBytes: Int = 12_000_000,
  /** A picture is read no larger than this on its longest side, in pixels; a larger one is scaled down first. */
  val maxImageSide: Int = 3_000,
  /** How long the phone waits for its text-to-speech engine to start before it says it cannot speak now. */
  val speechStartMillis: Long = 5_000,
  /** How long the phone waits for a Medra screen in front before it opens the photo picker from outside one. */
  val frontMillis: Long = 3_000,
  /** The most readings of what was said a listening gives back: the best one as `text`, the rest as `alternatives`. */
  val listenAlternatives: Int = 5,
  /** The longest prompt a part may show while the phone listens. */
  val listenPromptChars: Int = 200,
  /** How the phone listens when the server's settings do not say: the system's speech dialog, which needs no permission. */
  val listenMode: String = "dialog",
  /** How sure language identification must be before a text's language is taken as found, from 0 to 1. */
  val languageIdConfidence: Float = 0.5f,
  /** How long the phone waits for a language it does not have yet to download before it says it cannot translate now. */
  val translateDownloadMillis: Long = 180_000,
  /** How long one translation, or finding a text's language, may take once the languages are on the phone. */
  val translateMillis: Long = 30_000,
)
