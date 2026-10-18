package dev.medra.app.ui.fields

import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/** Speaking into the bar: [start] opens the system's own speech dialog (no permission of ours), [available] is false once it turned out there is none. */
class Dictation internal constructor(val available: Boolean, val start: () -> Unit)

/** The system's speech recognizer, whose words reach [onHeard]. Nothing is recorded or kept by Medra. */
@Composable
fun rememberDictation(onHeard: (String) -> Unit): Dictation {
  var missing by remember { mutableStateOf(false) }
  val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(onHeard)
  }
  return Dictation(!missing) {
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    try { launcher.launch(intent) } catch (_: ActivityNotFoundException) { missing = true }
  }
}
