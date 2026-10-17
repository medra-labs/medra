package dev.medra.app.ui.render.rich

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ImageBitmap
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
  val motion = LocalMotion.current
  val blur = LocalConversationMotion.current.blurRadius
  val progress = remember(image) { Animatable(if (motion.reduced) 1f else 0f) }
  LaunchedEffect(image) { if (!motion.reduced) progress.animateTo(1f, motion.open()) }
  Image(
    image,
    description,
    modifier.graphicsLayer {
      alpha = progress.value
      val radius = blurLeft(progress.value, blur.toPx())
      if (canBlur() && radius > 0.5f) renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
    },
    contentScale = contentScale,
  )
}
