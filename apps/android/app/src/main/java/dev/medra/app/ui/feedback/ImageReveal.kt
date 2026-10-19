package dev.medra.app.ui.feedback

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.medra.app.ui.chat.LocalChatSettings
import dev.medra.app.ui.components.Aurora
import dev.medra.app.ui.motion.EaseSoft
import dev.medra.app.ui.motion.LocalContainerMotion
import dev.medra.app.ui.motion.LocalMotion
import kotlin.random.Random

/** Everything the swarm needs for one picture in one box: the grid, where each grain starts and the picture's colour in each cell. */
private class Swarm(val grid: GrainGrid, val seeds: List<GrainSeed>, val colours: List<Color>)

/**
 * An image being made, becoming itself rather than appearing (elastic-ui's ImageReveal). While there is none yet the box
 * is the aurora thinking, and nothing else but the [status] line if there is one. When the image arrives, fine grains in
 * the aurora's colour come out of the light all over the box, and the whole swarm turns into the picture: each grain
 * travels to its place on a slight curve, takes the colour there and grows to meet its neighbours, and the image itself
 * comes into focus over the grains once they have settled. With less motion the picture is simply there. The bitmap
 * has to be readable (not a hardware bitmap): the grains take its colours.
 */
@Composable
fun ImageReveal(image: ImageBitmap?, description: String, modifier: Modifier = Modifier, aspect: Float = 1f, status: String? = null) {
  val motion = LocalMotion.current
  val look = LocalFeedbackMotion.current
  val chat = LocalChatSettings.current
  val container = LocalContainerMotion.current
  val tint = MaterialTheme.colorScheme.secondary
  val grainPx = with(LocalDensity.current) { look.imageGrain.toPx() }
  var box by remember { mutableStateOf(IntSize.Zero) }
  // Milliseconds since the picture arrived, frame by frame, until it is in focus over the grains.
  var since by remember { mutableLongStateOf(0L) }
  LaunchedEffect(image) {
    since = 0L
    if (image == null || motion.reduced) return@LaunchedEffect
    val start = withFrameNanos { it }
    while (grainsDrawn(since.toFloat(), look)) {
      val now = withFrameNanos { it }
      since = (now - start) / 1_000_000L
    }
  }
  val waiting = image == null
  val settled = image != null && (motion.reduced || since >= look.imageFocusMillis)

  val light = remember { Animatable(1f) }
  LaunchedEffect(waiting) { light.animateTo(if (waiting) 1f else 0f, tween(if (motion.reduced) 0 else 1000, easing = EaseSoft)) }
  val grains = remember { Animatable(1f) }
  LaunchedEffect(settled) { grains.animateTo(if (settled) 0f else 1f, tween(if (motion.reduced) 0 else 700, easing = EaseSoft)) }
  val focus = remember { Animatable(0f) }
  LaunchedEffect(settled) {
    if (settled) focus.animateTo(1f, tween(if (motion.reduced) 0 else container.waveItemMillis, easing = EaseSoft)) else focus.snapTo(0f)
  }
  val swarm = remember(image, box, grainPx) {
    if (image == null || box == IntSize.Zero) null
    else {
      val grid = grainGrid(box.width.toFloat(), box.height.toFloat(), grainPx)
      Swarm(grid, grainSeeds(grid, box.width.toFloat(), box.height.toFloat(), look, Random(image.hashCode())), coloursFor(image, grid))
    }
  }

  Box(
    modifier.aspectRatio(aspect).clip(RoundedCornerShape(12.dp)).onSizeChanged { box = it }.semantics { role = Role.Image; contentDescription = description },
  ) {
    if (light.value > 0.01f) {
      Box(Modifier.fillMaxSize().graphicsLayer { alpha = light.value }) {
        Aurora(level = chat.auroraIntensity.coerceAtLeast(0.5f), pace = if (waiting) 1f else 0f, driftMillis = chat.auroraDriftMillis, fadeMillis = chat.auroraFadeMillis, spread = if (waiting) look.auroraGather else 1f, layout = look.revealAurora)
      }
    }
    if (swarm != null && grains.value > 0.01f) {
      Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = grains.value }) {
        val now = since.toFloat()
        for (i in 0 until swarm.grid.count) {
          val f = grainFrame(swarm.seeds[i], swarm.grid.targetX(i), swarm.grid.targetY(i), grainPx, now, look)
          // A grain starts in the aurora's colour, a little lighter or deeper, and takes the picture's as it arrives.
          val own = lerp(tint, Color.White, swarm.seeds[i].tone * 0.5f)
          drawRect(lerp(own, swarm.colours[i], f.progress).copy(alpha = f.alpha), Offset(f.x - f.side / 2f, f.y - f.side / 2f), Size(f.side, f.side))
        }
      }
    }
    if (image != null && settled) Image(image, null, Modifier.fillMaxSize().graphicsLayer { alpha = focus.value }, contentScale = ContentScale.Crop)
    if (waiting && status != null) StatusText("$status…", Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 12.dp), working = true, color = MaterialTheme.colorScheme.onBackground)
  }
}

/** The picture's colour in each cell of the grid, the picture covering the box. */
private fun coloursFor(image: ImageBitmap, grid: GrainGrid): List<Color> {
  val bitmap = image.asAndroidBitmap()
  val crop = coverCrop(bitmap.width, bitmap.height, grid.cols, grid.rows)
  val small = Bitmap.createScaledBitmap(Bitmap.createBitmap(bitmap, crop.x, crop.y, crop.width, crop.height), grid.cols, grid.rows, true)
  val pixels = IntArray(grid.count)
  small.getPixels(pixels, 0, grid.cols, 0, 0, grid.cols, grid.rows)
  return pixels.map { Color(it) }
}
