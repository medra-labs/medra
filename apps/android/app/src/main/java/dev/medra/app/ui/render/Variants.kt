package dev.medra.app.ui.render

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.medra.app.contract.Emphasis
import dev.medra.app.contract.PieceSize

/** One value for each size a piece can take. */
data class BySize<T>(val sm: T, val md: T, val lg: T) {
  operator fun get(size: PieceSize?): T = when (size) { PieceSize.Sm -> sm; PieceSize.Lg -> lg; else -> md }
}

/**
 * What the variant axes look like on the phone, as one typed setting with defaults (AGENTS.md). The model names a variant
 * (an emphasis, a size, a tone); the sizes and tints it stands for are here, taken from the web's PieceView, and the md
 * size of a piece that had a look before the axes is the look it had, so an old call draws as it did.
 */
data class VariantLook(
  /** A piece with emphasis soft or solid sits on a tile with these corners. */
  val tileRadius: Dp = 20.dp,
  /** How much of a tone the round mark behind a row's icon or a callout's sign takes. */
  val markTint: Float = 0.22f,
  val markSize: BySize<Dp> = BySize(22.dp, 26.dp, 26.dp),
  // Stat.
  val statValue: BySize<TextUnit> = BySize(20.sp, 28.sp, 40.sp),
  /** A ring is this many times the figure's size across. */
  val statRing: Float = 4.4f,
  /** A sparkline is this many times the figure's size tall. */
  val statSpark: Float = 1.3f,
  val bulletHeight: Dp = 14.dp,
  val bulletMeasure: Dp = 6.dp,
  val goalMark: Dp = 2.dp,
  val sparkDot: Dp = 7.dp,
  // Row.
  val rowPhoto: BySize<Dp> = BySize(32.dp, 44.dp, 64.dp),
  val rowPhotoRadius: BySize<Dp> = BySize(10.dp, 14.dp, 18.dp),
  val rowTitle: BySize<TextUnit> = BySize(14.sp, 16.sp, 18.sp),
  val rowFigure: BySize<TextUnit> = BySize(18.sp, 18.sp, 24.sp),
  val rowFigureMin: BySize<Dp> = BySize(52.dp, 52.dp, 64.dp),
  val rowPadY: BySize<Dp> = BySize(4.dp, 8.dp, 8.dp),
  // Callout.
  /** How much of its tone a tinted callout's ground takes over the page. */
  val calloutTinted: Float = 0.14f,
  val calloutPad: BySize<Dp> = BySize(10.dp, 14.dp, 18.dp),
  val calloutTitle: BySize<TextUnit> = BySize(14.sp, 14.sp, 17.sp),
  val calloutText: BySize<TextUnit> = BySize(14.sp, 14.sp, 15.sp),
  // Metric.
  val metricValue: BySize<TextUnit> = BySize(22.sp, 28.sp, 40.sp),
  val metricBars: BySize<Dp> = BySize(96.dp, 128.dp, 168.dp),
  val metricLine: BySize<Dp> = BySize(56.dp, 84.dp, 110.dp),
  val metricDot: Dp = 10.dp,
  // Carousel: [card width, photo height] for the plain cards, a photo card, a poster and a step.
  val carouselText: BySize<Dp> = BySize(120.dp, 128.dp, 196.dp),
  val carouselPhoto: BySize<Pair<Dp, Dp>> = BySize(104.dp to 92.dp, 128.dp to 118.dp, 176.dp to 160.dp),
  val carouselPoster: BySize<Pair<Dp, Dp>> = BySize(118.dp to 168.dp, 150.dp to 214.dp, 190.dp to 270.dp),
  val carouselStep: BySize<Pair<Dp, Dp>> = BySize(104.dp to 92.dp, 168.dp to 140.dp, 176.dp to 160.dp),
  val carouselVersus: BySize<Dp> = BySize(110.dp, 150.dp, 200.dp),
  val carouselList: BySize<Dp> = BySize(52.dp, 68.dp, 88.dp),
  /** A lead carousel: the first one's photo height, and the small picture of the others below it. */
  val carouselLead: BySize<Dp> = BySize(140.dp, 190.dp, 240.dp),
  val carouselLeadSmall: Dp = 48.dp,
)

val LocalVariantLook = staticCompositionLocalOf { VariantLook() }

/** The colours a piece draws with on the ground its emphasis gives it. */
data class Inks(val ground: Color, val fg: Color, val fg2: Color, val muted: Color, val raised: Color, val solid: Boolean)

/** Ghost sits on the page, soft on the surface tone, solid in the fill tone with its ink. */
@Composable
fun inks(emphasis: Emphasis?): Inks {
  val c = MaterialTheme.colorScheme
  return when (emphasis) {
    Emphasis.Solid -> Inks(c.primary, c.onPrimary, c.onPrimary.copy(alpha = 0.8f), c.onPrimary.copy(alpha = 0.62f), c.onPrimary.copy(alpha = 0.14f), true)
    Emphasis.Soft -> Inks(c.surfaceVariant, c.onSurface, c.onSurface.copy(alpha = 0.78f), c.onSurfaceVariant, c.surfaceContainer, false)
    else -> Inks(Color.Transparent, c.onSurface, c.onSurface.copy(alpha = 0.78f), c.onSurfaceVariant, c.surfaceContainer, false)
  }
}
