package dev.medra.app.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** One line that fades at its end when it runs past its room, and keeps every letter when it fits. */
@Composable
fun FadingText(text: AnnotatedString, style: TextStyle, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
  var cut by remember(text) { mutableStateOf(false) }
  Text(
    text = text,
    style = style,
    color = color,
    maxLines = 1,
    softWrap = false,
    overflow = TextOverflow.Clip,
    onTextLayout = { cut = it.hasVisualOverflow },
    modifier =
      modifier.fillMaxWidth().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        if (cut) {
          val fade = 24.dp.toPx()
          drawRect(
            brush = Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = size.width, endX = size.width - fade),
            blendMode = BlendMode.DstIn,
          )
        }
      },
  )
}
