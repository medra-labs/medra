package dev.medra.app.ui.demo

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiScreen
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.ProvideLive
import dev.medra.app.ui.render.ProvideTap
import dev.medra.app.ui.render.ScrollingPage
import dev.openui.lang.Library
import dev.openui.lang.Session
import kotlinx.coroutines.delay

/** How many characters arrive at a time, and how long apart, when a sample is played as if a model were writing it. */
private const val CHUNK = 14
private const val EVERY_MS = 40L

/** An OpenUI text from the assets, streamed into a session and drawn with the same pieces as the scenarios. */
@Composable
fun OpenUiPreview(sample: String, onExit: () -> Unit, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  var screen by androidx.compose.runtime.remember { mutableStateOf(OpenUiScreen(null, emptyList())) }
  var taps by androidx.compose.runtime.remember { mutableStateOf<(String) -> Unit>({}) }
  val done by produceState(false, sample) {
    val assets = context.assets
    val library = Library.parse(assets.open("openui/library.json").bufferedReader().use { it.readText() })
    val text = assets.open("openui/samples/$sample.openui").bufferedReader().use { it.readText() }
    val session = Session(library)
    text.chunked(CHUNK).forEach {
      session.push(it)
      screen = OpenUiMapper.screen(session)
      delay(EVERY_MS)
    }
    session.end()
    screen = OpenUiMapper.screen(session)
    taps = { session.click(it) }
    value = true
  }
  BackHandler { onExit() }
  Column(modifier.fillMaxSize()) {
    // The screen works as it will in the chat: picks and ticks change it in place, and a button is only noted.
    screen.piece?.let { ProvideLive(screen.live) { ProvideTap(taps) { ScrollingPage(listOf(it), go = {}, modifier = Modifier.weight(1f).padding(horizontal = 20.dp).padding(top = 16.dp), key = sample) } } }
    if (done) Meta(if (screen.errors.isEmpty()) "No errors" else screen.errors.joinToString { it.code }, Modifier.padding(20.dp))
    else Text("…", style = MaterialTheme.typography.bodySmall)
  }
}
