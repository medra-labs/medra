package dev.medra.app.alarm

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.os.Bundle
import android.provider.MediaStore
import android.view.KeyEvent

/**
 * Music when an alarm rings, from any music app the person has (not one service): the app's media browser is asked to
 * play from a search, as Android Auto and assistants do, and, when it takes no browser, the app's own "play from search"
 * screen is opened. The ring counts the music as done only when the phone really hears music (AudioManager.isMusicActive);
 * otherwise the alarm sound plays (AlarmRingService).
 */
object RingMusicIntent {
  private const val BROWSER = "android.media.browse.MediaBrowserService"
  @Volatile private var started = false
  @Volatile private var browser: MediaBrowser? = null

  fun of(intent: Intent): RingMusic? {
    intent.getStringExtra(AlarmRing.EXTRA_MUSIC_URI)?.takeIf { it.isNotBlank() }?.let { return RingMusic.File(it) }
    val pkg = intent.getStringExtra(AlarmRing.EXTRA_MUSIC_PACKAGE)?.takeIf { it.isNotBlank() } ?: return null
    return RingMusic.App(pkg, intent.getStringExtra(AlarmRing.EXTRA_MUSIC_QUERY).orEmpty())
  }

  /** The music apps on the phone: every app that plays from a search or has a media browser, by name. */
  fun installed(context: Context): List<MusicApp> {
    val pm = context.packageManager
    val search = runCatching { pm.queryIntentActivities(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH), 0) }.getOrDefault(emptyList()).map { it.activityInfo.packageName }
    val browsers = runCatching { pm.queryIntentServices(Intent(BROWSER), 0) }.getOrDefault(emptyList()).map { it.serviceInfo.packageName }
    // Only apps the person opens themselves: the system's own media services (Bluetooth audio) have no launcher.
    return (search + browsers).distinct().filter { it != context.packageName && pm.getLaunchIntentForPackage(it) != null }.map { MusicApp(it, label(pm, it)) }.sortedBy { it.name.lowercase() }
  }

  private fun label(pm: PackageManager, pkg: String): String = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

  /** Asks [music]'s app to play: through its media browser first, its play-from-search screen otherwise. */
  fun start(context: Context, music: RingMusic.App) {
    started = true
    val extras = Bundle().apply { putString(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*") }
    val service = runCatching { context.packageManager.queryIntentServices(Intent(BROWSER).setPackage(music.packageName), 0).firstOrNull()?.serviceInfo }.getOrNull()
    if (service != null) {
      runCatching {
        val b = MediaBrowser(context, ComponentName(service.packageName, service.name), object : MediaBrowser.ConnectionCallback() {
          override fun onConnected() {
            val token = browser?.sessionToken ?: return
            val controls = MediaController(context, token).transportControls
            if (music.query.isBlank()) controls.play() else controls.playFromSearch(music.query, extras)
          }

          override fun onConnectionFailed() = openSearch(context, music, extras)
        }, null)
        browser = b
        b.connect()
      }.onFailure { openSearch(context, music, extras) }
    } else {
      openSearch(context, music, extras)
    }
  }

  private fun openSearch(context: Context, music: RingMusic.App, extras: Bundle) {
    runCatching {
      context.startActivity(
        Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage(music.packageName).putExtra(android.app.SearchManager.QUERY, music.query).putExtras(extras).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      )
    }
  }

  /** Whether the phone is playing music now: the check before the music counts as done. */
  fun heard(context: Context): Boolean = context.getSystemService(AudioManager::class.java)?.isMusicActive == true

  /** The ring stopped: music it asked for is paused, and its browser let go. */
  fun pause(context: Context) {
    if (!started) return
    started = false
    runCatching {
      val audio = context.getSystemService(AudioManager::class.java)
      audio?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
      audio?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
    }
    runCatching { browser?.disconnect() }
    browser = null
  }
}
