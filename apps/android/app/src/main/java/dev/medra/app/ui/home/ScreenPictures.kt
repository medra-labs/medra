package dev.medra.app.ui.home

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.medra.app.settings.OpenAppsSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * The picture of each card's last screen in Open apps, as a Samsung's recents show (docs/DECISIONS.md, "Talking to Medra
 * from anywhere stays on the screen"). Medra's own screens (a conversation, a Medra app) are pictured by Medra as they
 * leave the front ([KeepLastScreen]); the phone's other apps by the system's own snapshot, read through Shizuku when it is
 * ready (phone/screen/TaskShots.kt). Each is kept by its card's key (`chat:<id>`, `app:<id>`, `phone:<package>`), in
 * memory and on disk so a picture outlives Medra's process.
 */
object ScreenPictures {
  private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val _shown = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())

  /** The pictures read so far, by card key. */
  val shown: StateFlow<Map<String, ImageBitmap>> = _shown

  private val asks = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

  /** Asks every screen that keeps its picture to take it now (Open apps is about to cover it). */
  val takeNow = asks.asSharedFlow()

  fun askAll() { asks.tryEmit(Unit) }

  /** While Open apps covers the screen nothing is pictured: the cards would picture themselves. */
  @Volatile var covered: Boolean = false

  private fun folder(context: Context) = File(context.filesDir, "previews").apply { mkdirs() }

  private fun fileOf(context: Context, key: String) = File(folder(context), key.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("") + ".jpg")

  /** Keeps [jpeg] as the picture of [key]. */
  fun keep(context: Context, key: String, jpeg: ByteArray) {
    val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return
    _shown.update { it + (key to bitmap.asImageBitmap()) }
    io.launch { runCatching { fileOf(context, key).writeBytes(jpeg) } }
  }

  /** Reads the kept pictures of [keys] that are not in memory yet. */
  suspend fun load(context: Context, keys: Collection<String>) {
    val missing = keys.filter { it !in _shown.value }
    if (missing.isEmpty()) return
    val read = kotlinx.coroutines.withContext(Dispatchers.IO) {
      missing.mapNotNull { key -> fileOf(context, key).takeIf { it.isFile }?.let { f -> BitmapFactory.decodeFile(f.path)?.let { key to it.asImageBitmap() } } }
    }
    if (read.isNotEmpty()) _shown.update { it + read }
  }

  /** Forgets the picture of [key], as its card leaves Open apps. */
  fun forget(context: Context, key: String) {
    _shown.update { it - key }
    io.launch { runCatching { fileOf(context, key).delete() } }
  }

  /** Copies what [activity]'s window shows now, at [OpenAppsSettings.previewScale], and keeps it as the picture of [key]. */
  fun take(activity: Activity, key: String, settings: OpenAppsSettings) {
    if (!settings.previews || covered) return
    copy(activity, key, null, settings.previewScale, settings.previewQuality)
  }

  /**
   * Copies [area] of [activity]'s window (in window pixels) at [scale] and keeps it as the picture of [key], as a live
   * widget keeps its last look for the next time it loads. Skipped while Open apps covers the window.
   */
  fun copy(activity: Activity, key: String, area: android.graphics.Rect?, scale: Float, quality: Int) {
    if (covered) return
    val window = activity.window ?: return
    val view = window.decorView
    if (view.width <= 0 || view.height <= 0) return
    val whole = android.graphics.Rect(0, 0, view.width, view.height)
    val rect = area ?: whole
    if (rect.width() <= 0 || rect.height() <= 0 || !whole.contains(rect)) return
    val full = runCatching { Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888) }.getOrNull() ?: return
    runCatching {
      PixelCopy.request(window, rect, full, { result ->
        if (result != PixelCopy.SUCCESS) { full.recycle(); return@request }
        io.launch {
          val s = scale.coerceIn(0.1f, 1f)
          val small = if (s < 1f) Bitmap.createScaledBitmap(full, (full.width * s).toInt().coerceAtLeast(1), (full.height * s).toInt().coerceAtLeast(1), true).also { full.recycle() } else full
          val bytes = java.io.ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), it) }.toByteArray()
          small.recycle()
          kotlinx.coroutines.withContext(Dispatchers.Main) { keep(activity.applicationContext, key, bytes) }
        }
      }, Handler(Looper.getMainLooper()))
    }.onFailure { full.recycle() }
  }
}

/** The activity a context belongs to, through the wrappers round it (a theme, the app's own language). */
tailrec fun Context.findActivity(): Activity? = when (this) {
  is Activity -> this
  is android.content.ContextWrapper -> baseContext.findActivity()
  else -> null
}

/** The picture a card shows, by the key it is kept under: an agent at work shows its conversation. Null when there is none to show. */
fun pictureKey(card: OpenCard): String? = when (card) {
  is OpenCard.Phone, is OpenCard.MedraApp, is OpenCard.Chat -> card.key
  is OpenCard.AgentAtWork -> card.conversation?.let { "chat:$it" }
}

/**
 * Keeps the picture of the screen this is part of, as the card [key] of Open apps: a moment after it shows and after each
 * change of [version] (an answer that ended), when the screen is left for another app, and when Open apps is about to
 * cover it. Null [key] keeps nothing (a conversation the server has not named yet).
 */
@Composable
fun KeepLastScreen(key: String?, settings: OpenAppsSettings, version: Any? = null, settleMillis: Long = 700) {
  if (key == null || !settings.previews) return
  val activity = LocalContext.current.findActivity() ?: return
  val latest by rememberUpdatedState(key)
  LaunchedEffect(key, version) {
    delay(settleMillis)
    ScreenPictures.take(activity, latest, settings)
  }
  LaunchedEffect(key) { ScreenPictures.takeNow.collect { ScreenPictures.take(activity, latest, settings) } }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle, key) {
    val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) ScreenPictures.take(activity, latest, settings) }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
}
