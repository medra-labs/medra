package dev.medra.app.ui.motion

import androidx.compose.animation.core.CubicBezierEasing

/**
 * elastic-ui's own curves (packages/elastic-ui/src/styles/tokens.css), for the parts that copy its components. The rest
 * of the app uses [MedraEase], the one curve of docs/DESIGN.md.
 */
object ElasticEase {
  /** `--ease-out`. */
  val Out = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

  /** `--ease-in-out`, also what a plain `transition` uses: the opacity, scale and blur of a glyph. */
  val InOut = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

  /** `--ease-emphasized`: shape and position, the width of a button, the fold of a pill. */
  val Emphasized = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

  /** `--ease-glide`: a long, gentle landing. */
  val Glide = CubicBezierEasing(0.38f, 0.49f, 0f, 1f)

  /** `--ease-soft`: even from start to end, for content coming into focus. */
  val Soft = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
}
