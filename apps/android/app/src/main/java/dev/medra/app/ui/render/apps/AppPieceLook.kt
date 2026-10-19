package dev.medra.app.ui.render.apps

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** How the pieces apps are made of look and sound. Every one is a setting with a default. */
data class AppPieceLook(
  /** The bell at the end of a session, made on the phone. */
  val bellHertz: Double = 528.0,
  val bellSeconds: Double = 3.0,
  val bellVolume: Double = 0.55,
  /** Off, on, off, on... in milliseconds. */
  val bellVibration: LongArray = longArrayOf(0, 60, 120, 60),
  /** A day of the month grid. */
  val daySize: Dp = 36.dp,
  /** A day that is not due. */
  val offAlpha: Float = 0.35f,
)

val LocalAppPieceLook = staticCompositionLocalOf { AppPieceLook() }
