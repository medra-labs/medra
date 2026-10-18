package dev.medra.app.ui.render.rich

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import dev.medra.app.ui.motion.LocalConversationMotion
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.blurLeft
import dev.medra.app.ui.motion.canBlur
import dev.medra.app.ui.motion.open

/**
 * A picture that comes into focus when it is there, as in elastic-ui's image-reveal: it fades in out of a blur on the
 * shared open time. Where the system cannot blur (below Android 12) it only fades; with reduced motion it is just there.
 */
@Composable
fun RevealImage(image: ImageBitmap, description: String?, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
  val painter = remember(image) { BitmapPainter(image) }
  RevealPainter(painter, description, modifier, contentScale, ready = true)
}

/**
 * The same reveal for a picture that is still on its way: it stays invisible until [ready], then comes into focus.
 * A picture from the web is ready when it has loaded, and one that fails never becomes ready, so nothing is drawn.
 */
@Composable
fun RevealPainter(painter: Painter, description: String?, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop, ready: Boolean = true) {
  val motion = LocalMotion.current
  val blur = LocalConversationMotion.current.blurRadius
  val progress = remember(painter) { Animatable(if (motion.reduced && ready) 1f else 0f) }
  LaunchedEffect(painter, ready) {
    if (!ready) return@LaunchedEffect
    if (motion.reduced) progress.snapTo(1f) else progress.animateTo(1f, motion.open())
  }
  Image(
    painter,
    description,
    modifier.graphicsLayer {
      alpha = progress.value
      val radius = blurLeft(progress.value, blur.toPx())
      if (canBlur() && radius > 0.5f) renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
    },
    contentScale = contentScale,
  )
}
