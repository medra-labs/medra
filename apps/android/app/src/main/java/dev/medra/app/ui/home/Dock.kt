package dev.medra.app.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.medra.app.data.AppEntry
import dev.medra.app.ui.motion.FoldingRow

/** The apps kept at the bottom of the screen. They step aside, one after another, while the person talks to the assistant. */
@Composable
fun Dock(apps: List<AppEntry>, open: Boolean, fold: State<Float>, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  FoldingRow(count = apps.size, open = open, fold = fold, modifier = modifier.padding(horizontal = 30.dp)) { i ->
    AppIconImage(apps[i], Modifier.padding(vertical = 8.dp).clickable { context.open(apps[i]) })
  }
}
