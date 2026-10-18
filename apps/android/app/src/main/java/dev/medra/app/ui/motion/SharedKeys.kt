package dev.medra.app.ui.motion

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SharedTransitionScope.ResizeMode.Companion.RemeasureToBounds
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

/**
 * The key of the bar where the person asks. The home's bar and the conversation's bar both carry it, so the bar travels from
 * one to the other instead of one disappearing and another appearing.
 */
const val AskBarKey = "ask-bar"

/** Provided by the navigation for the whole app. Null where there is no shared transition (a preview, a test). */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

/** The scope of the screen being shown, provided around every navigation entry. Null outside the navigation. */
val LocalSharedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * Marks an element that keeps its identity from one screen to the next, so it travels to its new place. Without the scopes
 * it does nothing, so the screens still work and the navigation's plain crossfade shows instead. The size changes by
 * remeasuring, so text is never scaled.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedBar(key: Any = AskBarKey): Modifier {
  // Where the navigation hosts a ChatMorph the conversation grows out of the bar's box, so the bar need not also travel.
  if (key == AskBarKey && LocalAskBarOrigin.current != null) return this
  val shared = LocalSharedTransitionScope.current ?: return this
  val visibility = LocalSharedVisibilityScope.current ?: return this
  val motion = LocalMotion.current
  return with(shared) {
    this@sharedBar.sharedBounds(
      sharedContentState = rememberSharedContentState(key),
      animatedVisibilityScope = visibility,
      enter = fadeIn(motion.tweenOrSnap(motion.openMillis / 2)),
      exit = fadeOut(motion.tweenOrSnap(motion.openMillis / 2)),
      // The bar rises when a conversation opens and sinks when it closes, and each takes its own time.
      boundsTransform = { initial, target -> motion.tweenOrSnap(if (target.top <= initial.top) motion.openMillis else motion.closeMillis) },
      resizeMode = RemeasureToBounds,
    )
  }
}

/** The bar where the person asks, on the home or in a conversation. */
@Composable fun Modifier.sharedAskBar(): Modifier = sharedBar(AskBarKey)
