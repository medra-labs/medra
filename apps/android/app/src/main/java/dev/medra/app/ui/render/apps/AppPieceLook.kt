package dev.medra.app.ui.render.apps

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** How the pieces apps are made of look and sound. Every one is a setting with a default. */
data class AppPieceLook(
  /** Water in a glass or a bottle: an amount, so one hue (docs/DESIGN.md, Colors in data). */
  val waterLight: Color = Color(0xFF4A9BD1),
  val waterDark: Color = Color(0xFF6DB3E3),
  val vesselHeight: Dp = 200.dp,
  /** One slow swell of the water's surface. */
  val waveMillis: Int = 3200,
  val waveHeight: Dp = 5.dp,
  /** The breathing circle at its fullest, and how small it gets on the way out. */
  val breathSize: Dp = 220.dp,
  val breathSmallest: Float = 0.55f,
  /** The bell at the end of a session, made on the phone. */
  val bellHertz: Double = 528.0,
  val bellSeconds: Double = 3.0,
  val bellVolume: Double = 0.55,
  /** Off, on, off, on... in milliseconds. */
  val bellVibration: LongArray = longArrayOf(0, 60, 120, 60),
  /** A day of the month grid. */
  val daySize: Dp = 36.dp,
  /** A day that is not due, and the faces that are not picked. */
  val offAlpha: Float = 0.35f,
  val faceSize: Dp = 52.dp,
  /** How much a tap of the weight stepper adds. */
  val weightStep: Double = 2.5,
  /** How many lines of a list show before the rest fold away. */
  val listLines: Int = 6,
)

val LocalAppPieceLook = staticCompositionLocalOf { AppPieceLook() }
