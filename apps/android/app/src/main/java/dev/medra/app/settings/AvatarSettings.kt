package dev.medra.app.settings

/** The one thing an avatar carries for what its agent does (`assets/identity/agents.html`). */
enum class AvatarDetail { Companion, Tab, Cap, Band, Coin, Sprout }

/** What an avatar shows its agent is doing. Each state is a pose the avatar eases into. */
enum class AvatarState { Idle, Thinking, Working, Waiting, Blocked, Done }

/**
 * An agent's silhouette and tone: a superellipse of [roundness] (2 is an ellipse, higher is squarer), stretched by [width]
 * and [height], leaned by [lean], in a violet of [hue] (degrees) and [light] (percent).
 */
data class AvatarShape(val hue: Float, val light: Float, val roundness: Float, val width: Float, val height: Float, val lean: Float)

/**
 * Where a state takes the avatar. [breath] is how much it swells and [breathSpeed] how fast; [sway] rocks it, [hop] makes it
 * jump, [tilt] leans it in degrees and [shake] nudges it sideways. [lookX] and [lookY] move the eyes (-1 to 1), [open] is how
 * open they are (under [linesBelow] they become lines), [orbit] shows the dot that circles it, [halo] the soft ring that opens
 * round it, [grey] takes the colour away (0 to 1) and [happy] turns the eyes into smiling arcs.
 */
data class AvatarPose(
  val breath: Float = 0f,
  val breathSpeed: Float = 0f,
  val sway: Float = 0f,
  val hop: Float = 0f,
  val tilt: Float = 0f,
  val shake: Float = 0f,
  val lookX: Float = 0f,
  val lookY: Float = 0f,
  val open: Float = 1f,
  val orbit: Float = 0f,
  val halo: Float = 0f,
  val grey: Float = 0f,
  val happy: Float = 0f,
)

/** Colours as hue-saturation-lightness offsets from an agent's [AvatarShape.light]. */
data class AvatarTones(
  val bodySaturation: Float = 70f,
  /** The detail drawn lighter than the body (a band, a coin, the small companion). */
  val softSaturation: Float = 82f,
  val softLift: Float = 17f,
  val softMax: Float = 92f,
  /** The detail drawn darker than the body (a tab, a cap). */
  val deepSaturation: Float = 45f,
  val deepDrop: Float = 30f,
  val deepMin: Float = 26f,
  /** The orbiting dot and the halo. */
  val markSaturation: Float = 62f,
  val markDrop: Float = 8f,
  /** The eyes, the same on light and dark. */
  val eye: Long = 0xFF1C1830,
)

/** How fast each loop runs, in radians per second unless named otherwise, and how the avatar eases between states. */
data class AvatarMotion(
  /** The share of the way to a new pose covered in one sixtieth of a second. */
  val easePerFrame: Float = 0.07f,
  val swaySpeed: Float = 1.4f,
  val swayRock: Float = 4f,
  /** Hops per second while waiting. */
  val hopRate: Float = 1.3f,
  val hopHeight: Float = 6f,
  val shakeSpeed: Float = 2.2f,
  val shakeReach: Float = 1.2f,
  /** Rings per second of the halo. */
  val haloRate: Float = 0.8f,
  val orbitSpeed: Float = 3f,
  val blinkMillis: Int = 140,
  val blinkGapMinMillis: Int = 2200,
  val blinkGapMaxMillis: Int = 5700,
  /** How long the bounce of done lasts after it arrives. */
  val settleMillis: Int = 1200,
)

/**
 * Everything about the agents' avatars that someone could want to change, each with its default: the ranges a new agent's
 * variation is taken from, the hand-made ones for known agents, which detail goes with what, the six poses, the motion and
 * the sizes. The defaults are the ones of direction B in `assets/identity/agents.html`.
 */
data class AvatarSettings(
  val hues: ClosedFloatingPointRange<Float> = 240f..274f,
  val lights: ClosedFloatingPointRange<Float> = 56f..76f,
  val roundness: ClosedFloatingPointRange<Float> = 2.2f..3.2f,
  val widths: ClosedFloatingPointRange<Float> = 0.94f..1.08f,
  val heights: ClosedFloatingPointRange<Float> = 0.94f..1.05f,
  val leans: ClosedFloatingPointRange<Float> = -0.07f..0.07f,
  /** Agents (by id or template) with a variation chosen by hand. Any other agent gets one derived from its id. */
  val shapes: Map<String, AvatarShape> = mapOf(
    "general" to AvatarShape(258f, 70f, 2.4f, 1f, 1f, 0f),
    "planner" to AvatarShape(246f, 64f, 3.2f, 1.03f, 0.95f, 0f),
    "study" to AvatarShape(268f, 60f, 2.2f, 0.94f, 1.05f, 0.06f),
    "fitness" to AvatarShape(240f, 68f, 2.8f, 1.06f, 0.96f, 0f),
    "money" to AvatarShape(274f, 56f, 2.5f, 1f, 1f, -0.07f),
    "cooking" to AvatarShape(252f, 76f, 2.3f, 1.08f, 0.94f, 0f),
  ),
  /**
   * The detail for what an agent does, looked up by its id first and then by its icon. The general agent carries the small
   * companion, as in the logo.
   */
  val details: Map<String, AvatarDetail> = mapOf(
    "general" to AvatarDetail.Companion,
    "planner" to AvatarDetail.Tab,
    "study" to AvatarDetail.Cap,
    "fitness" to AvatarDetail.Band,
    "money" to AvatarDetail.Coin,
    "cooking" to AvatarDetail.Sprout,
    "sparkles" to AvatarDetail.Companion,
    "calendar" to AvatarDetail.Tab,
    "calendar-clock" to AvatarDetail.Tab,
    "graduation-cap" to AvatarDetail.Cap,
    "book-open" to AvatarDetail.Cap,
    "dumbbell" to AvatarDetail.Band,
    "wallet" to AvatarDetail.Coin,
    "coins" to AvatarDetail.Coin,
    "piggy-bank" to AvatarDetail.Coin,
    "chef-hat" to AvatarDetail.Sprout,
    "utensils" to AvatarDetail.Sprout,
    "salad" to AvatarDetail.Sprout,
  ),
  /** What an agent with no known detail gets, picked by its id. The companion is left out: it is Medra's own. */
  val pickable: List<AvatarDetail> = listOf(AvatarDetail.Tab, AvatarDetail.Cap, AvatarDetail.Band, AvatarDetail.Coin, AvatarDetail.Sprout),
  val poses: Map<AvatarState, AvatarPose> = mapOf(
    AvatarState.Idle to AvatarPose(breath = 0.022f, breathSpeed = 0.9f),
    AvatarState.Thinking to AvatarPose(breath = 0.018f, breathSpeed = 0.7f, sway = 1f, tilt = 3f, lookX = -0.7f, lookY = -0.8f, open = 0.85f),
    AvatarState.Working to AvatarPose(breath = 0.035f, breathSpeed = 3f, lookX = 0.35f, lookY = 0.3f, open = 0.62f, orbit = 1f),
    AvatarState.Waiting to AvatarPose(breath = 0.02f, breathSpeed = 1.2f, hop = 1f, lookY = 0.15f, open = 1.12f, halo = 1f),
    AvatarState.Blocked to AvatarPose(breath = 0.008f, breathSpeed = 0.5f, tilt = -8f, shake = 1f, lookY = 0.5f, open = 0.15f, grey = 0.65f),
    AvatarState.Done to AvatarPose(breath = 0.012f, breathSpeed = 0.6f, happy = 1f),
  ),
  /** Eyes less open than this are drawn as two lines. */
  val linesBelow: Float = 0.25f,
  /** Eyes more [AvatarPose.happy] than this are drawn as smiling arcs. */
  val arcsAbove: Float = 0.5f,
  /**
   * The backend says an agent is paused but has no state for being stuck. A paused agent cannot go on until the person
   * resumes it, so by default it shows as blocked.
   */
  val pausedAs: AvatarState = AvatarState.Blocked,
  /** How long a conversation's avatar smiles after an answer is done before it rests again. Zero keeps it smiling. */
  val doneHoldMillis: Int = 4000,
  /** Points round the outline before it is smoothed into curves. */
  val outlinePoints: Int = 36,
  val tones: AvatarTones = AvatarTones(),
  val motion: AvatarMotion = AvatarMotion(),
  /** The avatar in a card on the agents screen, in a conversation's header and in a row of conversations. */
  val cardDp: Int = 48,
  val headerDp: Int = 40,
  val rowDp: Int = 48,
  /** The avatar beside one line of text, as in the home's recent conversations. */
  val lineDp: Int = 24,
  /** The largest an avatar gets in the home's agents block, and the smallest it is allowed to shrink to. */
  val homeMaxDp: Int = 48,
  val homeMinDp: Int = 30,
)
