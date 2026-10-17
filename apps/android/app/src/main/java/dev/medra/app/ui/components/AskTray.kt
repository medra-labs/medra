package dev.medra.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.medra.app.R

/** The bar where the person asks. It does nothing yet unless it is given an action. */
@Composable
fun AskTray(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
  Box(
    modifier.fillMaxWidth()
      .height(52.dp)
      .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(percent = 50))
      .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
      .padding(horizontal = 20.dp),
    contentAlignment = Alignment.CenterStart,
  ) {
    Text(stringResource(R.string.ask), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}
