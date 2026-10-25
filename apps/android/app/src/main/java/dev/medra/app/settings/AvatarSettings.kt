package dev.medra.app.settings

/**
 * The one thing an avatar wears or carries for what its agent does, as the logo's small bubble
 * (`assets/identity/agents-logo.html`). [General] is the logo itself, Medra's own and every agent's with no known detail.
 */
enum class AvatarDetail { General, Headset, Mortarboard, Headband, Monocle, ChefHat, Pin, Beret }

/** What an avatar shows its agent is doing. Each state is a pose the avatar eases into. */
enum class AvatarState { Idle, Thinking, Working, Waiting, Blocked, Done }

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

/** The logo's two colours, the same for every agent and on light and dark, and the eyes. */
data class AvatarColors(
  val head: Long = 0xFF7C5CF0,
  val bubble: Long = 0xFFC4B5FA,
  val eye: Long = 0xFF1C1830,
)

/**
 * How the head makes room for its bubble and how both are softened, as in the reference page: the bubble, drawn with a
 * stroke of [gap] units, is cut out of the head, and each layer is blurred by [blur] units and cut back to a hard edge with
 * the alpha `scale * a + offset`. Below Android 12 nothing is blurred and the cut keeps its round joins.
 */
data class AvatarSoftening(val gap: Float = 9f, val blur: Float = 2.2f, val scale: Float = 22f, val offset: Float = -10f)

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
  /**
   * The states in which an avatar only breathes and blinks. Once it has settled in one, it is drawn [restFps] times a
   * second instead of every frame: the home, the chat and the agents show one all the time, and a breath this small looks
   * the same at a third of the frames (docs/DECISIONS.md, "Open").
   */
  val restStates: Set<AvatarState> = setOf(AvatarState.Idle, AvatarState.Done),
  /** Frames a second for an avatar at rest. 60 or more draws every frame. */
  val restFps: Int = 20,
)

/**
 * Everything about the agents' avatars that someone could want to change, each with its default: which detail goes with
 * which agent or icon, what each detail looks like, the colours, the softening, the six poses, the motion and the sizes.
 * The defaults are the ones of `assets/identity/agents-logo.html`.
 */
data class AvatarSettings(
  /**
   * The detail for what an agent does, looked up by its id first and then by its icon. An agent with neither known gets
   * [fallback].
   */
  val details: Map<String, AvatarDetail> = mapOf(
    "general" to AvatarDetail.General,
    "planner" to AvatarDetail.Headset,
    "study" to AvatarDetail.Mortarboard,
    "fitness" to AvatarDetail.Headband,
    "money" to AvatarDetail.Monocle,
    "cooking" to AvatarDetail.ChefHat,
    "travel" to AvatarDetail.Pin,
    "reading" to AvatarDetail.Beret,
    "sparkles" to AvatarDetail.General,
    "bot" to AvatarDetail.General,
    "calendar" to AvatarDetail.Headset,
    "calendar-clock" to AvatarDetail.Headset,
    "calendar-days" to AvatarDetail.Headset,
    "graduation-cap" to AvatarDetail.Mortarboard,
    "school" to AvatarDetail.Mortarboard,
    "dumbbell" to AvatarDetail.Headband,
    "activity" to AvatarDetail.Headband,
    "wallet" to AvatarDetail.Monocle,
    "coins" to AvatarDetail.Monocle,
    "piggy-bank" to AvatarDetail.Monocle,
    "chef-hat" to AvatarDetail.ChefHat,
    "utensils" to AvatarDetail.ChefHat,
    "salad" to AvatarDetail.ChefHat,
    "plane" to AvatarDetail.Pin,
    "map-pin" to AvatarDetail.Pin,
    "map" to AvatarDetail.Pin,
    "luggage" to AvatarDetail.Pin,
    "book" to AvatarDetail.Beret,
    "book-open" to AvatarDetail.Beret,
    "library" to AvatarDetail.Beret,
  ),
  val fallback: AvatarDetail = AvatarDetail.General,
  /** What each detail looks like, in the reference page's 100-unit box. */
  val figures: Map<AvatarDetail, AvatarFigure> = AvatarFigures.defaults,
  val colors: AvatarColors = AvatarColors(),
  val softening: AvatarSoftening = AvatarSoftening(),
  val poses: Map<AvatarState, AvatarPose> = mapOf(
    AvatarState.Idle to AvatarPose(breath = 0.025f, breathSpeed = 0.7f),
    AvatarState.Thinking to AvatarPose(breath = 0.02f, breathSpeed = 0.6f, sway = 1f, tilt = 3f, lookX = -0.7f, lookY = -0.8f, open = 0.85f),
    AvatarState.Working to AvatarPose(breath = 0.04f, breathSpeed = 2.4f, lookX = 0.35f, lookY = 0.3f, open = 0.62f, orbit = 1f),
    AvatarState.Waiting to AvatarPose(breath = 0.02f, breathSpeed = 1.2f, hop = 1f, lookY = 0.15f, open = 1.12f, halo = 1f),
    AvatarState.Blocked to AvatarPose(breath = 0.01f, breathSpeed = 0.5f, tilt = -8f, shake = 1f, lookY = 0.5f, open = 0.15f, grey = 0.65f),
    AvatarState.Done to AvatarPose(breath = 0.015f, breathSpeed = 0.6f, happy = 1f),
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
  val motion: AvatarMotion = AvatarMotion(),
  /** The avatar in a card on the agents screen, in a conversation's header and in a row of conversations. */
  val cardDp: Int = 48,
  val headerDp: Int = 40,
  val rowDp: Int = 48,
  /** The avatar beside one line of text, as in the home's recent conversations. */
  val lineDp: Int = 24,
  /** The name tag above a helper's words in a generated chat. */
  val tagDp: Int = 24,
  /** The largest an avatar gets in the home's agents block, and the smallest it is allowed to shrink to. */
  val homeMaxDp: Int = 48,
  val homeMinDp: Int = 30,
)
