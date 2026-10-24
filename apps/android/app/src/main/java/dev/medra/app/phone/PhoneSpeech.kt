package dev.medra.app.phone

import android.content.Context
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dev.medra.app.settings.CapabilitySettings
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reading a text aloud with the phone's own text-to-speech engine. One voice at a time: a new call stops the one before,
 * which fails as cancelled. A call reports spoken only once the engine says it finished, and fails when nothing would be
 * heard (no engine, no voice for the language, the media volume at zero).
 */
object PhoneSpeech {
  private class Utterance(val id: String, val answer: CompletableDeferred<CapResult>, val owner: Any?)

  private var engine: TextToSpeech? = null
  private var current: Utterance? = null

  suspend fun speak(context: Context, request: SpeakRequest, owner: Any? = null, settings: CapabilitySettings = CapabilitySettings()): CapResult {
    val app = context.applicationContext
    val tts = engine(app, settings) ?: return CapResult.Failed(CapError.UNAVAILABLE, "this phone has no text-to-speech engine that started")
    val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    if (audio != null && audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
      return CapResult.Failed(CapError.FAILED, "the phone's media volume is at zero, so nothing would be heard")
    }
    if (request.text.length > TextToSpeech.getMaxSpeechInputLength()) {
      return CapResult.Failed(CapError.INVALID, "the phone's voice reads at most ${TextToSpeech.getMaxSpeechInputLength()} characters at once")
    }
    val utterance = Utterance(UUID.randomUUID().toString(), CompletableDeferred(), owner)
    val started = withContext(Dispatchers.Main) {
      val language = tts.setLanguage(Locale.forLanguageTag(request.language))
      if (language == TextToSpeech.LANG_MISSING_DATA || language == TextToSpeech.LANG_NOT_SUPPORTED) {
        return@withContext CapResult.Failed(CapError.UNAVAILABLE, "the phone has no voice for ${request.language}")
      }
      tts.setSpeechRate(request.rate)
      tts.setPitch(request.pitch)
      synchronized(this@PhoneSpeech) {
        current?.answer?.complete(CapResult.Failed(CapError.CANCELLED, "a newer call interrupted this one"))
        current = utterance
      }
      if (tts.speak(request.text, TextToSpeech.QUEUE_FLUSH, null, utterance.id) != TextToSpeech.SUCCESS) {
        finish(utterance.id, CapResult.Failed(CapError.FAILED, "the voice did not take the text"))
      }
      null
    }
    if (started != null) return started
    return try {
      utterance.answer.await()
    } finally {
      // The caller went away (the conversation closed): its voice stops with it.
      if (!utterance.answer.isCompleted) stopIf { it === utterance }
    }
  }

  /** Stops the voice when [owner] (a part, or an agent's action) is the one speaking, as when the part goes away. */
  fun stop(owner: Any) = stopIf { it.owner === owner }

  private fun stopIf(test: (Utterance) -> Boolean) {
    val stopped = synchronized(this) { current?.takeIf(test)?.also { current = null } } ?: return
    stopped.answer.complete(CapResult.Failed(CapError.CANCELLED, "the voice was stopped"))
    engine?.stop()
  }

  private fun finish(id: String, result: CapResult) {
    val done = synchronized(this) { current?.takeIf { it.id == id }?.also { current = null } } ?: return
    done.answer.complete(result)
  }

  /** The engine, started once and kept; one that does not start in time is dropped, to be tried again on the next call. */
  private suspend fun engine(app: Context, settings: CapabilitySettings): TextToSpeech? {
    engine?.let { return it }
    val ready = CompletableDeferred<Boolean>()
    val tts = withContext(Dispatchers.Main) { TextToSpeech(app) { status -> ready.complete(status == TextToSpeech.SUCCESS) } }
    val ok = withTimeoutOrNull(settings.speechStartMillis) { ready.await() } == true
    if (!ok) {
      runCatching { tts.shutdown() }
      return null
    }
    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
      override fun onStart(utteranceId: String?) {}
      override fun onDone(utteranceId: String?) { utteranceId?.let { finish(it, CapResult.Done(JsonObject(mapOf("spoken" to JsonPrimitive(true))))) } }
      @Deprecated("Deprecated in Java")
      override fun onError(utteranceId: String?) { utteranceId?.let { finish(it, CapResult.Failed(CapError.FAILED, "the voice stopped with an error")) } }
      override fun onError(utteranceId: String?, errorCode: Int) { utteranceId?.let { finish(it, CapResult.Failed(CapError.FAILED, "the voice stopped with error $errorCode")) } }
      override fun onStop(utteranceId: String?, interrupted: Boolean) { utteranceId?.let { finish(it, CapResult.Failed(CapError.CANCELLED, "the voice was stopped")) } }
    })
    synchronized(this) { engine?.let { runCatching { tts.shutdown() }; return it }; engine = tts }
    return tts
  }
}
