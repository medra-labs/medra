package dev.medra.app.settings

/**
 * How the phone collects the signals the person allowed (docs/DECISIONS.md, "Learning through permissions, on the phone").
 * Every collector sends in batches through WorkManager, so the phone wakes as seldom as a launcher's own housekeeping.
 */
data class LearningSettings(
  /** How often a batch is gathered and sent. WorkManager does not go under 15 minutes. */
  val batchMinutes: Int = 30,
  /** A batch waits for the battery not to be low. */
  val batteryNotLow: Boolean = true,
  /** The most items one batch carries; the server refuses more than `learning.max_batch_items` (5000). */
  val maxBatchItems: Int = 2000,
  /** The first time a kind is collected, how far back the phone's own history is read (screen and app use). */
  val firstLookBackHours: Int = 24,
  /** App use is summed per app over intervals of this length. */
  val appUseBucketMinutes: Int = 60,
  /** A screen change the receiver heard and one the usage history has within this many seconds are the same change. */
  val screenSameSeconds: Int = 10,
  /** Calendar events are read from this many days back... */
  val calendarPastDays: Int = 1,
  /** ...to this many days ahead. */
  val calendarAheadDays: Int = 14,
  /** Whether an event's title is sent with it. The summary and the agents read what is on by it. */
  val calendarTitles: Boolean = true,
  /** Two fixes within this many metres are the same place. Coarse on purpose: a place, not a track. */
  val placeRadiusMeters: Double = 150.0,
  /** A stay shorter than this is passing by, not a visit. */
  val minVisitMinutes: Int = 20,
  /** A gap without fixes longer than this ends a visit. */
  val visitGapMinutes: Int = 120,
  /** A fix less accurate than this is not used. */
  val maxFixAccuracyMeters: Float = 500f,
  /** How often the phone asks for a location point while points are on, at balanced power. Android may give fewer in the background. */
  val pointsIntervalMinutes: Int = 5,
  /** How long Android may hold points before handing them over together, which saves battery. They still carry their own times. */
  val pointsMaxDelayMinutes: Int = 15,
  /** A point less accurate than this is not kept. */
  val pointsMaxAccuracyMeters: Float = 500f,
  /** A point says the phone was collecting for this long after it, unless the next one comes sooner. Longer silences are gaps. */
  val pointsGapMinutes: Int = 30,
  /** How many points the phone keeps waiting for the next batch, at most. The oldest go first. */
  val pointsKept: Int = 2000,
  /** How many screen changes the phone keeps waiting for the next batch, at most, while the server cannot be reached. The oldest go first. */
  val screenChangesKept: Int = 2000,
  /** How many notifications the phone keeps waiting for the next batch, at most. The oldest go first. */
  val notificationsKept: Int = 2000,
  /** Whether the home's "Mientras no estabas" block shows one thing Medra can add, gently, at its end. */
  val offerOnHome: Boolean = true,
  /** How many reading items (learning/Reading.kt) the phone keeps waiting for the next batch, at most. The oldest go first. */
  val readingKept: Int = 500,
  /** An answer in view for less than this is not reported: the person never really had it in front of them. */
  val readingMinSeconds: Double = 1.0,
  /** The device reading items say they come from (the server's `phone` or `computer`). */
  val readingDevice: String = "phone",
  /**
   * What the person types that asks for an answer in another form, by what it asks (the server's `shorter`, `longer`,
   * `visual`, `text`). A phrase counts as whole words, without case or accents, anywhere in the message.
   */
  val readingAsks: Map<String, List<String>> = mapOf(
    "shorter" to listOf(
      "más corto", "más corta", "más breve", "resúmelo", "menos texto", "en pocas palabras", "demasiado largo",
      "shorter", "short version", "tldr", "too long", "in short", "be brief", "briefly",
    ),
    "longer" to listOf(
      "más largo", "más larga", "más detalle", "más detallado", "con más detalle", "desarróllalo", "amplíalo", "explícalo mejor",
      "longer", "more detail", "in more detail", "elaborate", "expand on", "go deeper",
    ),
    "visual" to listOf(
      "con tabla", "con una tabla", "en tabla", "en una tabla", "hazme una tabla", "en una lista", "con un gráfico", "con una gráfica",
      "as a table", "in a table", "make a table", "as a list", "with a chart", "in a chart",
    ),
    "text" to listOf(
      "solo dime", "sólo dime", "dímelo en texto", "solo texto", "sin tabla", "sin pantalla",
      "just tell me", "just text", "plain text", "no table", "without a table",
    ),
  ),
)
