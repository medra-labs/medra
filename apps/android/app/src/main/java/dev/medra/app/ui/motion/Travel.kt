package dev.medra.app.ui.motion

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp

/** A message on its way from the bar to the thread: whose turn it is, where its text started in the window, and what it says. */
data class Flight(val index: Int, val from: Offset, val text: String)

/** Where a travelling element is at [progress], between where it started and where it lands. The landing can itself be moving, as a thread that scrolls. */
internal fun travelled(from: Offset, to: Offset, progress: Float): Offset = lerp(from, to, progress.coerceIn(0f, 1f))
