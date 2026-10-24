package dev.medra.app.phone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dev.medra.app.settings.CapabilitySettings
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reading the text in a photo on the phone, with ML Kit's Latin recognizer through Play services: the model is not in the
 * APK, Play services gets it the first time, and nothing leaves the phone but the text. A phone without Play services, or
 * one that has not got the model yet, answers unavailable.
 */
object PhoneOcr {
  suspend fun read(context: Context, request: OcrRequest, settings: CapabilitySettings = CapabilitySettings()): CapResult {
    if (request.script != "latin") return CapResult.Failed(CapError.UNAVAILABLE, "this phone reads only the Latin script for now")
    val app = context.applicationContext
    if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app) != ConnectionResult.SUCCESS) {
      return CapResult.Failed(CapError.UNAVAILABLE, "this phone has no Google Play services to read with")
    }
    val bytes = request.image ?: run {
      request.prompt?.let { prompt -> withContext(Dispatchers.Main) { Toast.makeText(app, prompt, Toast.LENGTH_LONG).show() } }
      when (val picked = PhotoPicks.pick(app, settings)) {
        is Picked.Photo -> picked.bytes
        is Picked.Not -> return picked.why
      }
    }
    val image = withContext(Dispatchers.Default) { imageOf(bytes, settings.maxImageSide) } ?: return CapResult.Failed(CapError.INVALID, "the picture is not an image the phone can open")
    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    return try {
      val text = suspendCancellableCoroutine<Result<Text>> { done ->
        recognizer.process(image)
          .addOnSuccessListener { if (done.isActive) done.resume(Result.success(it)) }
          .addOnFailureListener { if (done.isActive) done.resume(Result.failure(it)) }
      }
      text.fold({ CapResult.Done(shape(it.text, it.textBlocks.map { b -> b.text to b.boundingBox?.let { r -> Box(r.left, r.top, r.width(), r.height()) } }, request.maxChars)) }) { e ->
        if (e is MlKitException && e.errorCode == MlKitException.UNAVAILABLE) CapResult.Failed(CapError.UNAVAILABLE, "the reading model is not on this phone yet; Play services is getting it")
        else CapResult.Failed(CapError.FAILED, e.message ?: "the reading failed")
      }
    } finally {
      recognizer.close()
    }
  }

  /** A block's place in the picture, in its pixels. */
  data class Box(val x: Int, val y: Int, val width: Int, val height: Int)

  /**
   * The answer as the contract shapes it: `{ text, blocks: [{ text, box }] }`, with the text cut to [maxChars] and only the
   * blocks that fit in it, so what comes back is never more than the person allowed.
   */
  fun shape(text: String, blocks: List<Pair<String, Box?>>, maxChars: Int): JsonObject {
    var room = maxChars
    val kept = blocks.takeWhile { (t, _) -> (room - t.length >= 0).also { room -= t.length } }.map { (t, box) ->
      JsonObject(buildMap {
        put("text", JsonPrimitive(t))
        box?.let { put("box", JsonObject(mapOf("x" to JsonPrimitive(it.x), "y" to JsonPrimitive(it.y), "width" to JsonPrimitive(it.width), "height" to JsonPrimitive(it.height)))) }
      })
    }
    return JsonObject(mapOf("text" to JsonPrimitive(text.take(maxChars)), "blocks" to JsonArray(kept)))
  }

  /** The picture as ML Kit takes it: decoded no larger than [maxSide] on its longest side, turned as its EXIF says. */
  private fun imageOf(bytes: ByteArray, maxSide: Int): InputImage? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val rotation = runCatching {
      when (ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90
        ExifInterface.ORIENTATION_ROTATE_180 -> 180
        ExifInterface.ORIENTATION_ROTATE_270 -> 270
        else -> 0
      }
    }.getOrDefault(0)
    return InputImage.fromBitmap(bitmap, rotation)
  }
}

/** What came of opening the photo picker: the photo's bytes, or why there are none. */
sealed interface Picked {
  class Photo(val bytes: ByteArray) : Picked
  data class Not(val why: CapResult.Failed) : Picked
}

/**
 * The system's photo picker, opened for one reading at a time from whichever Medra screen is in front (an app's own task
 * or Medra's), and waited for. The photo is read into memory before the picker's screen closes, while the phone still
 * lets Medra read it.
 */
object PhotoPicks {
  private val waiting = ConcurrentHashMap<Long, CompletableDeferred<Picked>>()
  private val next = AtomicLong(1)
  internal const val EXTRA_ID = "dev.medra.app.pick"
  internal const val EXTRA_MAX = "dev.medra.app.pick.max"

  suspend fun pick(context: Context, settings: CapabilitySettings): Picked {
    val id = next.getAndIncrement()
    val answer = CompletableDeferred<Picked>()
    waiting[id] = answer
    try {
      MedraForeground.inFront(settings.frontMillis)
      val from: Context = MedraForeground.activity() ?: context
      val intent = Intent(from, PhotoPickActivity::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_MAX, settings.maxImageBytes)
      if (from !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      val started = withContext(Dispatchers.Main) { runCatching { from.startActivity(intent) } }
      if (started.isFailure) return Picked.Not(CapResult.Failed(CapError.UNAVAILABLE, "the photo picker could not open"))
      return answer.await()
    } finally {
      waiting.remove(id)
    }
  }

  internal fun waits(id: Long): Boolean = waiting.containsKey(id)

  internal fun deliver(id: Long, picked: Picked) { waiting.remove(id)?.complete(picked) }
}

/** A see-through screen that opens the photo picker and hands back what was picked (phone/PhoneOcr.kt). */
class PhotoPickActivity : ComponentActivity() {
  private val id by lazy { intent.getLongExtra(PhotoPicks.EXTRA_ID, -1) }
  private val max by lazy { intent.getIntExtra(PhotoPicks.EXTRA_MAX, CapabilitySettings().maxImageBytes) }

  private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
    if (uri == null) return@registerForActivityResult done(Picked.Not(CapResult.Failed(CapError.CANCELLED, "no photo was picked")))
    lifecycleScope.launch {
      val bytes = withContext(Dispatchers.IO) {
        runCatching { contentResolver.openInputStream(uri)?.use { it.readNBytesCompat(max + 1) } }.getOrNull()
      }
      done(
        when {
          bytes == null -> Picked.Not(CapResult.Failed(CapError.FAILED, "the photo could not be opened"))
          bytes.size > max -> Picked.Not(CapResult.Failed(CapError.INVALID, "the photo is larger than $max bytes"))
          else -> Picked.Photo(bytes)
        },
      )
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // Nobody waits any more (Medra was restarted while the picker was open): nothing to hand back.
    if (!PhotoPicks.waits(id)) return finish()
    if (savedInstanceState == null) picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
  }

  override fun onDestroy() {
    // Closed without an answer: the call that waits is told it was cancelled, never left waiting.
    if (isFinishing) PhotoPicks.deliver(id, Picked.Not(CapResult.Failed(CapError.CANCELLED, "the picker was closed")))
    super.onDestroy()
  }

  private fun done(picked: Picked) {
    PhotoPicks.deliver(id, picked)
    finish()
  }
}

/** Up to [limit] bytes of the stream; more than that means the picture is too large. */
private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
  val out = java.io.ByteArrayOutputStream()
  val buffer = ByteArray(64 * 1024)
  while (out.size() < limit) {
    val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
    if (n < 0) break
    out.write(buffer, 0, n)
  }
  return out.toByteArray()
}
