package dev.medra.app.phone

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import dev.medra.app.settings.CapabilitySettings
import dev.medra.app.ui.fields.canDictate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Listening to the person through the phone's own speech dialog: it shows that it is listening, it needs no microphone
 * permission of Medra's, and Medra gets only the words. A phone with no app that answers the dialog answers unavailable.
 */
object PhoneListen {
  private val waiting = ConcurrentHashMap<Long, CompletableDeferred<CapResult>>()
  private val next = AtomicLong(1)
  internal const val EXTRA_ID = "dev.medra.app.listen"
  internal const val EXTRA_LANGUAGE = "dev.medra.app.listen.language"
  internal const val EXTRA_PROMPT = "dev.medra.app.listen.prompt"
  internal const val EXTRA_ALTERNATIVES = "dev.medra.app.listen.alternatives"

  suspend fun listen(context: Context, request: ListenRequest, settings: CapabilitySettings = CapabilitySettings()): CapResult {
    val app = context.applicationContext
    if (!canDictate(app)) return CapResult.Failed(CapError.UNAVAILABLE, "this phone has no speech recognizer")
    val id = next.getAndIncrement()
    val answer = CompletableDeferred<CapResult>()
    waiting[id] = answer
    try {
      MedraForeground.inFront(settings.frontMillis)
      val from: Context = MedraForeground.activity() ?: app
      val intent = Intent(from, ListenActivity::class.java)
        .putExtra(EXTRA_ID, id)
        .putExtra(EXTRA_LANGUAGE, request.language)
        .putExtra(EXTRA_PROMPT, request.prompt)
        .putExtra(EXTRA_ALTERNATIVES, request.alternatives)
      if (from !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      val started = withContext(Dispatchers.Main) { runCatching { from.startActivity(intent) } }
      if (started.isFailure) return CapResult.Failed(CapError.UNAVAILABLE, "the speech dialog could not open")
      return answer.await()
    } finally {
      waiting.remove(id)
    }
  }

  /**
   * What the speech dialog's answer comes to, as the contract shapes it: `{ text, alternatives, language }`. Nothing
   * recognised is an empty text; closing the dialog is cancelled; the recognizer's own errors fail with what they were.
   */
  fun heard(resultCode: Int, results: List<String>?, language: String): CapResult {
    val said = results.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
    fun done(words: List<String>) = CapResult.Done(
      JsonObject(mapOf("text" to JsonPrimitive(words.firstOrNull().orEmpty()), "alternatives" to JsonArray(words.drop(1).map(::JsonPrimitive)), "language" to JsonPrimitive(language))),
    )
    @Suppress("DEPRECATION")
    return when (resultCode) {
      Activity.RESULT_OK -> done(said)
      Activity.RESULT_CANCELED -> CapResult.Failed(CapError.CANCELLED, "the speech dialog was closed")
      RecognizerIntent.RESULT_NO_MATCH -> done(emptyList())
      RecognizerIntent.RESULT_AUDIO_ERROR -> CapResult.Failed(CapError.FAILED, "the microphone could not be used")
      RecognizerIntent.RESULT_NETWORK_ERROR -> CapResult.Failed(CapError.FAILED, "the speech recognizer needs a network it could not reach")
      RecognizerIntent.RESULT_SERVER_ERROR -> CapResult.Failed(CapError.FAILED, "the speech recognizer's server failed")
      else -> CapResult.Failed(CapError.FAILED, "the speech recognizer stopped with error $resultCode")
    }
  }

  internal fun waits(id: Long): Boolean = waiting.containsKey(id)

  internal fun deliver(id: Long, result: CapResult) { waiting.remove(id)?.complete(result) }
}

/** A see-through screen that opens the system's speech dialog and hands back what was heard (phone/PhoneListen.kt). */
class ListenActivity : ComponentActivity() {
  private val id by lazy { intent.getLongExtra(PhoneListen.EXTRA_ID, -1) }
  private val language by lazy { intent.getStringExtra(PhoneListen.EXTRA_LANGUAGE).orEmpty() }

  private val dialog = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    done(PhoneListen.heard(result.resultCode, result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS), language))
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // Nobody waits any more (Medra was restarted while the dialog was open): nothing to hand back.
    if (!PhoneListen.waits(id)) return finish()
    if (savedInstanceState != null) return
    val speech = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
      .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
      .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, intent.getIntExtra(PhoneListen.EXTRA_ALTERNATIVES, CapabilitySettings().listenAlternatives))
    if (language.isNotBlank()) speech.putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
    intent.getStringExtra(PhoneListen.EXTRA_PROMPT)?.let { speech.putExtra(RecognizerIntent.EXTRA_PROMPT, it) }
    try {
      dialog.launch(speech)
    } catch (_: ActivityNotFoundException) {
      done(CapResult.Failed(CapError.UNAVAILABLE, "this phone has no speech recognizer"))
    }
  }

  override fun onDestroy() {
    // Closed without an answer: the call that waits is told it was cancelled, never left waiting.
    if (isFinishing) PhoneListen.deliver(id, CapResult.Failed(CapError.CANCELLED, "the speech dialog was closed"))
    super.onDestroy()
  }

  private fun done(result: CapResult) {
    PhoneListen.deliver(id, result)
    finish()
  }
}
