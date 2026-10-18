package dev.medra.app.ui.components

import androidx.compose.foundation.background
import dev.medra.app.ui.motion.pressTone
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

/** One of the two answers of a question: a tone change on press, 48 dp tall so a thumb finds it. */
@Composable
fun AnswerButton(label: String, fill: androidx.compose.ui.graphics.Color, ink: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
  Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).background(fill).pressTone(CircleShape, onClick = onClick).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
    Text(label, style = MaterialTheme.typography.labelLarge, color = ink)
  }
}

/** The two answers of a question in place, the same as the permission card: the first is the one that does it. */
@Composable
fun TwoAnswers(yes: String, no: String, onYes: () -> Unit, onNo: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    AnswerButton(yes, colors.primary, colors.onPrimary, onYes)
    AnswerButton(no, colors.surfaceContainer, colors.onSurface, onNo)
  }
}

