package dev.medra.app.ui.feedback

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The timings and sizes of the feedback and list pieces, with elastic-ui's values as defaults. What comes into focus takes
 * its time and its stagger from [dev.medra.app.ui.motion.ContainerMotion] (the one wave of the app), folding from
 * [dev.medra.app.settings.MotionSettings.closeMillis]; only what is particular to these pieces is here. Everything is a
 * setting, so the look can change without touching the screens.
 */
data class FeedbackMotion(
  /** An item that goes fades where it stands for this long, keeping its room. */
  val leaveMillis: Int = 160,
  /** The items that stayed slide to their new place over this long. */
  val slideMillis: Int = 450,
  /** An item that arrives waits this long after the rest started to make room for it. */
  val makeRoomMillis: Int = 300,
  /** Text that becomes other text: letters travel over this long. */
  val textMorphMillis: Int = 350,
  /** A wait shorter than this shows no placeholder at all, so it never flashes. */
  val skeletonDelayMillis: Int = 300,
  /** One crossing of the band over a placeholder. */
  val skeletonSweepMillis: Int = 1800,
  /** The strength of that band over the placeholder, as a share of the text colour. */
  val skeletonBand: Float = 0.06f,
  /** One turn of the status shimmer, and how faint the letters are outside its band. */
  val sheenMillis: Int = 2000,
  val sheenFaint: Float = 0.45f,
  /** The width of the fading edge of a line that runs past its room, and how long it takes to come or go. */
  val fadeEdge: Dp = 24.dp,
  val fadeEdgeMillis: Int = 350,
  /** What an avatar's picture takes to come in. */
  val avatarFadeMillis: Int = 300,
  /** The aurora's lights draw in while thinking, spread while answering and sink once a conversation is at rest. */
  val auroraGather: Float = 0.85f,
  val auroraSpread: Float = 1.1f,
  val auroraSink: Float = 0.2f,
  /** How much of the way to a new pace the lights cover every frame. */
  val auroraPaceEase: Float = 0.03f,
  /**
   * The aurora behind a conversation while an agent works: one light at the bottom edge, with no wash over the rest, so
   * it reads as a presence and not as spots on the page.
   */
  val chatAurora: AuroraLook = AuroraLook(edgeLights, wash = 0f, pivotY = 1f),
  /** The aurora a picture comes out of while it is made: the reference's four lights under a wash. */
  val revealAurora: AuroraLook = AuroraLook(referenceLights, wash = 0.18f, pivotY = 0.5f),
  /**
   * The aurora's four colours, one per light, all of the violet family (violet says an agent is here). Dark and light
   * each have their own set; the light set is paler and, with [auroraLightFactor], much fainter, so text stays readable.
   */
  val auroraColorsDark: List<Color> = listOf(Color(0xFF6D4AD8), Color(0xFF8B5CF6), Color(0xFF5B3FBF), Color(0xFF9D6BE8)),
  val auroraColorsLight: List<Color> = listOf(Color(0xFFA78BFA), Color(0xFFC4B5FD), Color(0xFFB79CF5), Color(0xFFD0B4FA)),
  /** How strong the lights are over a light ground, as a share of their strength over a dark one. */
  val auroraLightFactor: Float = 0.7f,
  /** How far each light's glow reaches, as a multiple of its box: above 1 the lights overlap into one wash. */
  val auroraReach: Float = 1.45f,
  /** How strong the lights are, as a share of the level; the wash under them takes its layout's share of the same. */
  val auroraStrength: Float = 0.85f,
  /** An image being made: its grains come out of the light, travel to their place and the picture comes into focus over them. */
  val imageGrain: Dp = 4.dp,
  val imageEmergeMillis: Int = 350,
  val imageTravelMillis: Int = 1100,
  /** The picture comes into focus this long after the grains appear. */
  val imageFocusMillis: Int = 1700,
  /** Each grain sets off up to this long late, and curves by up to this many pixels on its way. */
  val imageDelayMillis: Int = 500,
  val imageSwirl: Float = 60f,
  /** The scroll indicator: a short line that slides down the edge, however long the page. */
  val indicatorLength: Dp = 40.dp,
  val indicatorWidth: Dp = 5.dp,
  val indicatorGrabbedWidth: Dp = 7.dp,
  /** Room kept clear at each end of the edge, and from the edge itself. */
  val indicatorInset: Dp = 8.dp,
  val indicatorEdge: Dp = 6.dp,
  /** How long it stays after the last scroll, and after it first appears (a flash, to say there is more). */
  val indicatorLingerMillis: Int = 900,
  val indicatorFlashMillis: Int = 1400,
  val indicatorFadeMillis: Int = 300,
  /** A scroll that starts within this long of a touch counts as the person's own. */
  val indicatorHandsMillis: Int = 600,
  /** Its strength at rest and while it is held, as a share of the text colour. */
  val indicatorTone: Float = 0.22f,
  val indicatorGrabbedTone: Float = 0.40f,
)

val LocalFeedbackMotion = staticCompositionLocalOf { FeedbackMotion() }
