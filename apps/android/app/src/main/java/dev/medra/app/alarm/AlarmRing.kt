package dev.medra.app.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.medra.app.R
import dev.medra.app.reminders.Reminders
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The ring: a foreground service that plays the alarm sound (alarm usage, so it sounds through silent and Do not disturb as
 * the clock's alarm does) and vibrates until the person stops or snoozes it, with a notification on the `alarm` channel
 * that covers the screen when the phone allows full screen (AlarmRingActivity). When the service cannot start, the
 * notification itself rings, insistent, until it is answered.
 */
object AlarmRing {
  const val CHANNEL = "alarm"
  const val ACTION_START = "dev.medra.app.alarm.RING"
  const val ACTION_STOP = "dev.medra.app.alarm.STOP"
  const val ACTION_SNOOZE = "dev.medra.app.alarm.SNOOZE"
  const val NOTIFICATION_ID = 7100
  const val EXTRA_MUSIC_PACKAGE = "music_package"
  const val EXTRA_MUSIC_QUERY = "music_query"
  const val EXTRA_MUSIC_URI = "music_uri"
  const val EXTRA_VIBRATE = "vibrate"
  private val _ringing = MutableStateFlow<String?>(null)

  /** The night that is ringing now, or null. The ringing screen closes when it goes. */
  val ringing: StateFlow<String?> = _ringing

  internal fun ringing(night: String?) {
    _ringing.value = night
  }

  fun sound(): Uri = runCatching { Uri.parse(AlarmFallback.settings.sound) }.getOrNull() ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)

  val attributes: AudioAttributes =
    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

  fun channel(context: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    val channel = NotificationChannel(CHANNEL, context.getString(R.string.alarm_channel), NotificationManager.IMPORTANCE_HIGH).apply {
      description = context.getString(R.string.alarm_channel_about)
      setSound(sound(), attributes)
      enableVibration(AlarmFallback.settings.vibrate)
      vibrationPattern = AlarmFallback.settings.vibration.toLongArray()
      setBypassDnd(true)
      lockscreenVisibility = Notification.VISIBILITY_PUBLIC
    }
    manager.createNotificationChannel(channel)
  }

  // What a routine's ring says (routines/PhoneStepRunner.kt), by its night; the Despertador's says its own words.
  private val labels = java.util.concurrent.ConcurrentHashMap<String, String>()

  fun labelOf(night: String): String? = labels[night]

  /** What the ring's notification and screen say for [night]: a routine's label, or the Despertador's words. */
  fun words(context: Context, night: String): Pair<String, String> =
    if (AlarmFallback.isRoutine(night)) (labels[night] ?: context.getString(R.string.routine_ring_title)) to context.getString(R.string.routine_ring_text)
    else if (night.startsWith(AlarmRings.PREFIX)) (labels[night]?.takeIf { it.isNotBlank() } ?: context.getString(R.string.alarms_ring_title)) to context.getString(R.string.alarms_ring_text)
    else context.getString(R.string.alarm_ring_title) to context.getString(R.string.alarm_ring_text)

  /**
   * Starts ringing for [night]; a routine's ring, or an alarm's, says [label]. With [music] the ring first asks for it and
   * plays the alarm sound only if no music is heard soon after (AlarmsSettings.musicCheckSeconds); [vibrate] off, it does not vibrate.
   */
  fun start(context: Context, night: String, label: String? = null, music: RingMusic? = null, vibrate: Boolean = true) {
    if (label != null) labels[night] = label
    val intent = Intent(context, AlarmRingService::class.java).setAction(ACTION_START).putExtra(AlarmFallback.EXTRA_NIGHT, night).putExtra(EXTRA_VIBRATE, vibrate)
    when (music) {
      is RingMusic.App -> intent.putExtra(EXTRA_MUSIC_PACKAGE, music.packageName).putExtra(EXTRA_MUSIC_QUERY, music.query)
      is RingMusic.File -> intent.putExtra(EXTRA_MUSIC_URI, music.uri)
      null -> Unit
    }
    runCatching { ContextCompat.startForegroundService(context, intent) }.onFailure { insistent(context, night) }
  }

  fun stop(context: Context) {
    runCatching { context.startService(Intent(context, AlarmRingService::class.java).setAction(ACTION_STOP)) }
      .onFailure { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID); ringing(null) }
  }

  fun snooze(context: Context) {
    val night = ringing.value
    stop(context)
    if (night != null) AlarmFallback.snooze(context, night)
  }

  private fun action(context: Context, action: String, code: Int): PendingIntent =
    PendingIntent.getService(context, code, Intent(context, AlarmRingService::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

  /** The ring's notification. [silent] when the service plays the sound itself; otherwise the channel's sound, insistent. */
  fun notification(context: Context, night: String, silent: Boolean): Notification {
    channel(context)
    val screen = PendingIntent.getActivity(
      context,
      NOTIFICATION_ID,
      Intent(context, AlarmRingActivity::class.java).putExtra(AlarmFallback.EXTRA_NIGHT, night).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val builder = NotificationCompat.Builder(context, CHANNEL)
      .setSmallIcon(R.drawable.ic_stat_medra)
      .setContentTitle(words(context, night).first)
      .setContentText(words(context, night).second)
      .setCategory(NotificationCompat.CATEGORY_ALARM)
      .setPriority(NotificationCompat.PRIORITY_MAX)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setOngoing(true)
      .setContentIntent(screen)
      .addAction(0, context.getString(R.string.alarm_stop), action(context, ACTION_STOP, 1))
      .addAction(0, context.getString(R.string.alarm_snooze, AlarmFallback.settings.snoozeMinutes), action(context, ACTION_SNOOZE, 2))
    // Full screen only where the phone allows it (Android 14 on, a special access); otherwise a heads-up with its actions.
    if (AlarmFallback.canFullScreen(context)) builder.setFullScreenIntent(screen, true)
    if (silent) builder.setSilent(true)
    return builder.build().apply { if (!silent) flags = flags or Notification.FLAG_INSISTENT }
  }

  /** When the service cannot start: the notification rings on its own, again and again, until answered. */
  fun insistent(context: Context, night: String) {
    if (!Reminders.canNotify(context)) return
    ringing(night)
    runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification(context, night, silent = false)) }
  }
}

/** Rings until stopped. Started by the night's alarm, which lets a foreground service start from the background. */
class AlarmRingService : Service() {
  private var player: MediaPlayer? = null
  private var vibrator: Vibrator? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      AlarmRing.ACTION_START -> ring(intent.getStringExtra(AlarmFallback.EXTRA_NIGHT) ?: "", RingMusicIntent.of(intent), intent.getBooleanExtra(AlarmRing.EXTRA_VIBRATE, true))
      AlarmRing.ACTION_SNOOZE -> {
        val night = AlarmRing.ringing.value
        end()
        night?.let { AlarmFallback.snooze(this, it) }
      }
      AlarmRing.ACTION_STOP -> {
        val night = AlarmRing.ringing.value
        end()
        // Parar on one of the Despertador's alarms: its "Buenos días", when it has one, is asked for and said.
        night?.let { MorningSpeech.dismissed(applicationContext, it) }
      }
      else -> end()
    }
    return START_NOT_STICKY
  }

  private fun ring(night: String, music: RingMusic? = null, vibrateOn: Boolean = true) {
    val note = AlarmRing.notification(this, night, silent = true)
    val started = runCatching {
      val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED else 0
      ServiceCompat.startForeground(this, AlarmRing.NOTIFICATION_ID, note, type)
    }.isSuccess
    if (!started) {
      // Without exact alarms Android 14 does not let this service run in front: the notification rings by itself.
      AlarmRing.insistent(this, night)
      stopSelf()
      return
    }
    AlarmRing.ringing(night)
    // Without permission to notify, the ring's notification and its Parar are hidden: the ring screen opens instead.
    if (ringFace(Reminders.canNotify(this)) == RingFace.Screen) {
      runCatching {
        startActivity(Intent(this, AlarmRingActivity::class.java).putExtra(AlarmFallback.EXTRA_NIGHT, night).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION))
      }
    }
    if (player == null) {
      when (music) {
        // A file on the phone plays as the alarm, with alarm usage; if it cannot be read, the alarm sound plays.
        is RingMusic.File -> player = play(android.net.Uri.parse(music.uri)) ?: play(AlarmRing.sound())
        // An app is asked to play; only when music is really heard soon after does the alarm sound stay quiet.
        is RingMusic.App -> {
          RingMusicIntent.start(this, music)
          handler.postDelayed({ if (AlarmRing.ringing.value == night && !RingMusicIntent.heard(this) && player == null) player = play(AlarmRing.sound()) }, AlarmRings.settings.musicCheckSeconds.coerceAtLeast(1) * 1000L)
        }
        null -> player = play(AlarmRing.sound())
      }
    }
    val s = AlarmFallback.settings
    if (vibrateOn && s.vibrate && s.vibration.isNotEmpty()) {
      vibrator = if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java)?.defaultVibrator else @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)
      runCatching {
        if (Build.VERSION.SDK_INT >= 26) vibrator?.vibrate(VibrationEffect.createWaveform(s.vibration.toLongArray(), 0), AlarmRing.attributes)
        else @Suppress("DEPRECATION") vibrator?.vibrate(s.vibration.toLongArray(), 0)
      }
    }
  }

  private val handler = android.os.Handler(android.os.Looper.getMainLooper())

  /** Plays [uri] looping with alarm usage, or null when it cannot be read. */
  private fun play(uri: Uri): MediaPlayer? =
    runCatching {
      MediaPlayer().apply {
        setAudioAttributes(AlarmRing.attributes)
        setDataSource(this@AlarmRingService, uri)
        isLooping = true
        prepare()
        start()
      }
    }.getOrNull()?.takeIf { it.isPlaying }

  private fun end() {
    handler.removeCallbacksAndMessages(null)
    RingMusicIntent.pause(this)
    runCatching { player?.stop() }
    player?.release()
    player = null
    vibrator?.cancel()
    vibrator = null
    AlarmRing.ringing(null)
    NotificationManagerCompat.from(this).cancel(AlarmRing.NOTIFICATION_ID)
    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  override fun onDestroy() {
    runCatching { player?.release() }
    vibrator?.cancel()
    super.onDestroy()
  }
}
