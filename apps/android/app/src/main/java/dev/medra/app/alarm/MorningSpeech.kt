package dev.medra.app.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import dev.medra.app.data.Connection
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Buenos días" (docs/DECISIONS.md, the Despertador's speech): when one of the Despertador's alarms is dismissed on the
 * phone and its alarm has the speech, the server writes the words then (`POST /alarms/{id}/dismissed`) and says where they
 * are said. On the phone the audio the server made is played, or else the phone's own voice says the text; on the TV the
 * TV's page says it and the phone does nothing ([speakHow]).
 */
object MorningSpeech {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var player: MediaPlayer? = null
  private var tts: TextToSpeech? = null

  /** The ring of [night] was dismissed: when it is an alarm with the speech, it is asked for and said. */
  fun dismissed(context: Context, night: String) {
    if (!night.startsWith(AlarmRings.PREFIX)) return
    val id = night.removePrefix(AlarmRings.PREFIX)
    val ring = AlarmRings.kept(context).firstOrNull { it.nightId == id } ?: AlarmRings.lastFired(context)?.takeIf { it.nightId == id }
    if (ring == null || !ring.speech) return
    val app = context.applicationContext
    scope.launch {
      val answer = runCatching { AlarmsClient().dismissed(ring.alarm, ring.nightId) }.getOrNull()
      if (answer is AlarmAnswer.Done) say(app, answer.value)
    }
  }

  /** Says [reply] as [speakHow] decides. */
  suspend fun say(context: Context, reply: SpeechReply) {
    when (speakHow(reply)) {
      SpeakHow.Audio -> if (!playAudio(context, reply.audioUrl!!)) speakText(context, reply.text)
      SpeakHow.PhoneVoice -> speakText(context, reply.text)
      SpeakHow.Tv, SpeakHow.Nothing -> Unit
    }
  }

  /** Fetches the server's audio with the connection's auth and plays it once; false when it cannot be fetched or played. */
  private suspend fun playAudio(context: Context, path: String): Boolean {
    val file = File(context.cacheDir, "morning-speech.audio")
    val got = runCatching { Connection.shared().download(path, file, 30_000) }.getOrDefault(false)
    if (!got) return false
    return withContext(Dispatchers.Main) {
      runCatching {
        player?.release()
        player = MediaPlayer().apply {
          setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
          setDataSource(file.absolutePath)
          setOnCompletionListener { it.release(); if (player === it) player = null }
          prepare()
          start()
        }
        true
      }.getOrDefault(false)
    }
  }

  /** The phone's own voice, in the person's language. */
  private suspend fun speakText(context: Context, text: String) {
    if (text.isBlank()) return
    withContext(Dispatchers.Main) {
      tts?.shutdown()
      var engine: TextToSpeech? = null
      engine = TextToSpeech(context) { status ->
        if (status == TextToSpeech.SUCCESS) {
          engine?.language = Locale.getDefault()
          engine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "medra-morning")
        }
      }
      tts = engine
    }
  }
}
