package dev.medra.app.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.medra.app.ui.chat.Composer
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase

/** What the field opened by holding Home, or by Ask Medra on a selection, says before the person writes: a quote, or nothing. */
data class TalkRequest(val quote: String? = null, val nonce: Long = System.nanoTime())

/**
 * Medra's field with the microphone, opened by holding Home or sliding up from it, and by Ask Medra on selected text with
 * that text quoted above it (docs/DECISIONS.md). It rises from the bottom over whatever is open, the same field as a
 * conversation's ([Composer]), ready to write. What is sent starts a conversation with it ([onSend], the quote included);
 * a tap above it, or Back, puts it away.
 */
@Composable
fun TalkSheet(request: TalkRequest?, onSend: (String) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
  val motion = LocalMotion.current
  // Registered when it shows, so it is the newest and comes before the screens' own back.
  if (request != null) BackHandler { onClose() }
  Box(modifier.fillMaxSize()) {
    if (request != null) Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose))
    AnimatedVisibility(
      request != null,
      Modifier.align(Alignment.BottomCenter),
      enter = slideInVertically(tween(if (motion.reduced) 0 else motion.openMillis, easing = MedraEase)) { it } + fadeIn(tween(if (motion.reduced) 0 else motion.closeMillis)),
      exit = slideOutVertically(tween(if (motion.reduced) 0 else motion.closeMillis, easing = MedraEase)) { it } + fadeOut(tween(if (motion.reduced) 0 else motion.closeMillis)),
    ) {
      val colors = MaterialTheme.colorScheme
      val shape = RoundedCornerShape(28.dp)
      Column(
        Modifier.imePadding().padding(8.dp).fillMaxWidth().clip(shape).background(colors.surfaceContainerLow).border(BorderStroke(1.dp, colors.outlineVariant), shape)
          .padding(12.dp).testTag("talk-sheet"),
      ) {
        request?.quote?.let { quote ->
          Row(Modifier.height(IntrinsicSize.Min).padding(start = 4.dp, end = 4.dp, bottom = 10.dp)) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(colors.outlineVariant))
            Text(quote, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
          }
        }
        // A new field each time it opens, so what was typed for one quote does not stay for the next.
        androidx.compose.runtime.key(request?.nonce) {
          Composer(working = false, onSend = { said -> if (said.isBlank()) false else { onSend(said); true } }, onStop = {}, writeAtStart = true)
        }
      }
    }
  }
}

/** The message a conversation opens with, the quoted selection first when there is one, as [format] lays them out. */
fun talkMessage(said: String, quote: String?, format: String): String = if (quote.isNullOrBlank()) said else format.format(quote.trim(), said.trim())
