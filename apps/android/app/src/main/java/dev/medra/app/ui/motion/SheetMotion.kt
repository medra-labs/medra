package dev.medra.app.ui.motion

import androidx.compose.ui.geometry.Rect

/** How far a sheet that rises from the bottom still has to travel at [progress]: all of [travel] when closed, none when open. */
fun riseOffset(progress: Float, travel: Float): Float = (1f - progress.coerceIn(0f, 1f)) * travel

/** The rectangle a sheet fills when it is open: the whole layer but the strip [topGap] left at the top. */
fun sheetBounds(width: Float, height: Float, topGap: Float): Rect = Rect(0f, topGap.coerceAtMost(height), width, height)
