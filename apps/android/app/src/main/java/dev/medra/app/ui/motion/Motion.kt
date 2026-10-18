package dev.medra.app.ui.motion

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import dev.medra.app.settings.MotionSettings

/** The curve iOS uses for sheets and drawers, and the web demo too: quick to start, a long soft landing, no bounce. */
val MedraEase = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

/**
 * The three curves of elastic-ui's tokens.css, for the containers that follow it (the chat opening out of the bar, popovers,
 * toasts, disclosures). Emphasized is for shapes that change size, soft for content coming into focus, glide for a long
 * gentle landing; none bounces.
 */
val EaseEmphasized = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
val EaseSoft = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
val EaseGlide = CubicBezierEasing(0.38f, 0.49f, 0f, 1f)

/** CSS `ease-out`, which PageTransition brings the new page in with. */
val EaseOutCss = CubicBezierEasing(0f, 0f, 0.58f, 1f)

val LocalMotion = staticCompositionLocalOf { MotionSettings() }

/** The motion in force: the defaults, or none at all when the system's animation scale is off. */
@Composable
fun ProvideMotion(base: MotionSettings = MotionSettings(), content: @Composable () -> Unit) {
  val context = LocalContext.current
  val motion = remember(base) { base.reducedIf(animationsOff(context)) }
  CompositionLocalProvider(LocalMotion provides motion, content = content)
}

private fun animationsOff(context: Context): Boolean =
  Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

fun <T> MotionSettings.open(): FiniteAnimationSpec<T> = tween(openMillis, easing = MedraEase)

fun <T> MotionSettings.close(): FiniteAnimationSpec<T> = tween(closeMillis, easing = MedraEase)

fun <T> MotionSettings.press(): FiniteAnimationSpec<T> = tween(pressMillis, easing = MedraEase)

fun <T> MotionSettings.wipe(): FiniteAnimationSpec<T> = tween(wipeMillis, easing = MedraEase)
