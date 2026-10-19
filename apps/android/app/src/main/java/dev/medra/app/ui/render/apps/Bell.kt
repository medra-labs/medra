package dev.medra.app.ui.render.apps

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * The end of a session: a soft bell, made on the phone, and a short vibration. It follows the system: with the ringer on, the
 * bell plays at the notification volume and the phone vibrates if it vibrates for notifications; on vibrate only it vibrates;
 * on silent it does nothing.
 */
object Bell {
  fun ring(context: Context, look: AppPieceLook = AppPieceLook()) {
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
    when (audio.ringerMode) {
      AudioManager.RINGER_MODE_SILENT -> return
      AudioManager.RINGER_MODE_VIBRATE -> vibrate(context, look)
      else -> {
        runCatching { play(look) }
        vibrate(context, look)
      }
    }
  }

  private fun play(look: AppPieceLook) {
    val rate = 22050
    val samples = bellSamples(rate, look.bellSeconds, look.bellHertz, look.bellVolume)
    val track = AudioTrack.Builder()
      .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
      .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
      .setBufferSizeInBytes(samples.size * 2)
      .setTransferMode(AudioTrack.MODE_STATIC)
      .build()
    track.write(samples, 0, samples.size)
    track.setNotificationMarkerPosition(samples.size - 1)
    track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
      override fun onMarkerReached(t: AudioTrack) { t.release() }
      override fun onPeriodicNotification(t: AudioTrack) = Unit
    })
    track.play()
  }

  private fun vibrate(context: Context, look: AppPieceLook) {
    val vibrator = if (Build.VERSION.SDK_INT >= 31) (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    else @Suppress("DEPRECATION") (context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)
    if (vibrator?.hasVibrator() != true) return
    runCatching {
      if (Build.VERSION.SDK_INT >= 26) vibrator.vibrate(VibrationEffect.createWaveform(look.bellVibration, -1))
      else @Suppress("DEPRECATION") vibrator.vibrate(look.bellVibration, -1)
    }
  }
}
