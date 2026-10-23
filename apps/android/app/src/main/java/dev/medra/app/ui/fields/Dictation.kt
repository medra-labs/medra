package dev.medra.app.ui.fields

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** Speaking into the bar: [start] opens the system's own speech dialog (no permission of ours), [available] is false when the phone has no recognizer, or once a launch found none. */
class Dictation internal constructor(val available: Boolean, val start: () -> Unit)

/** Whether the phone has an app that answers the speech dialog; without one the microphone is not shown at all. */
fun canDictate(context: Context): Boolean =
  context.packageManager.queryIntentActivities(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), PackageManager.MATCH_DEFAULT_ONLY).isNotEmpty()

/** Whether a microphone is drawn anywhere (the chat bar, the home's Ask bar, the Ask widget): voice is on and dictation works. */
fun micShown(voice: Boolean, context: Context): Boolean = voice && canDictate(context)

/** The system's speech recognizer, whose words reach [onHeard]. Nothing is recorded or kept by Medra. */
@Composable
fun rememberDictation(onHeard: (String) -> Unit): Dictation {
  val context = LocalContext.current
  var missing by remember { mutableStateOf(!canDictate(context)) }
  val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(onHeard)
  }
  return Dictation(!missing) {
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    try { launcher.launch(intent) } catch (_: ActivityNotFoundException) { missing = true }
  }
}
