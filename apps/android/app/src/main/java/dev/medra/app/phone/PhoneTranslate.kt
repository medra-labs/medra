package dev.medra.app.phone

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import dev.medra.app.settings.CapabilitySettings
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Translating a text on the phone with ML Kit: nothing leaves the phone. Each language is a pack ML Kit downloads the
 * first time it is needed, only on Wi-Fi unless the person changed that (`capabilities.translate.wifi_only`). Finding a
 * text's language goes through Play services, so its model is not in the APK either.
 */
object PhoneTranslate {
  /** Whether a call may go on now: the packs are there, or one is missing and the network allows getting it. */
  fun mayGo(missing: Boolean, wifiOnly: Boolean, onWifi: Boolean): Boolean = !missing || !wifiOnly || onWifi

  /** The answer as the contract shapes it. */
  fun shape(text: String, from: String, to: String): JsonObject =
    JsonObject(mapOf("text" to JsonPrimitive(text), "from" to JsonPrimitive(from), "to" to JsonPrimitive(to)))

  suspend fun translate(context: Context, request: TranslateRequest, settings: CapabilitySettings = CapabilitySettings()): CapResult {
    val app = context.applicationContext
    val found = request.from ?: when (val identified = identify(app, request.text, settings)) {
      is CapResult.Failed -> return identified
      is CapResult.Done -> (identified.value["language"] as JsonPrimitive).content
    }
    val from = TranslateLanguage.fromLanguageTag(found) ?: return CapResult.Failed(CapError.UNAVAILABLE, "the phone cannot translate from $found")
    val to = TranslateLanguage.fromLanguageTag(request.to) ?: return CapResult.Failed(CapError.UNAVAILABLE, "the phone cannot translate into ${request.to}")
    if (from == to) return CapResult.Done(shape(request.text, from, to))

    val models = RemoteModelManager.getInstance()
    val missing = listOf(from, to).filterNot { lang ->
      task(models.isModelDownloaded(TranslateRemoteModel.Builder(lang).build())).getOrNull() == true
    }
    if (!mayGo(missing.isNotEmpty(), request.wifiOnly, onWifi(app))) {
      return CapResult.Failed(CapError.UNAVAILABLE, "the language pack for ${missing.joinToString(" and ")} is not on the phone yet; it downloads on Wi-Fi")
    }
    val translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build())
    return try {
      if (missing.isNotEmpty()) {
        val conditions = DownloadConditions.Builder().apply { if (request.wifiOnly) requireWifi() }.build()
        val got = withTimeoutOrNull(settings.translateDownloadMillis) { task(translator.downloadModelIfNeeded(conditions)) }
          ?: return CapResult.Failed(CapError.UNAVAILABLE, "the language pack for ${missing.joinToString(" and ")} did not download in time")
        got.exceptionOrNull()?.let { return CapResult.Failed(CapError.UNAVAILABLE, "the language pack could not download: ${it.message ?: it.javaClass.simpleName}") }
      }
      val done = withTimeoutOrNull(settings.translateMillis) { task(translator.translate(request.text)) }
        ?: return CapResult.Failed(CapError.FAILED, "the translation took too long")
      done.fold({ CapResult.Done(shape(it, from, to)) }) { CapResult.Failed(CapError.FAILED, it.message ?: "the translation failed") }
    } finally {
      translator.close()
    }
  }

  /** The text's language as a code (`{ language }`), through Play services; a text it cannot tell fails as failed. */
  private suspend fun identify(app: Context, text: String, settings: CapabilitySettings): CapResult {
    if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app) != ConnectionResult.SUCCESS) {
      return CapResult.Failed(CapError.UNAVAILABLE, "this phone has no Google Play services to find the text's language; say from")
    }
    val client = LanguageIdentification.getClient(LanguageIdentificationOptions.Builder().setConfidenceThreshold(settings.languageIdConfidence).build())
    return try {
      val found = withTimeoutOrNull(settings.translateMillis) { task(client.identifyLanguage(text)) }
        ?: return CapResult.Failed(CapError.FAILED, "finding the text's language took too long")
      found.fold({ tag ->
        val code = CapArgs.translateCode(tag)
        if (tag == "und" || code == null) CapResult.Failed(CapError.FAILED, "the phone could not tell the text's language; say from")
        else CapResult.Done(JsonObject(mapOf("language" to JsonPrimitive(code))))
      }) { CapResult.Failed(CapError.UNAVAILABLE, "the language model is not on this phone yet: ${it.message ?: it.javaClass.simpleName}") }
    } finally {
      client.close()
    }
  }

  private fun onWifi(app: Context): Boolean {
    val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
    return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
  }

  private suspend fun <T> task(task: Task<T>): Result<T> = suspendCancellableCoroutine { done ->
    task.addOnSuccessListener { if (done.isActive) done.resume(Result.success(it)) }
      .addOnFailureListener { if (done.isActive) done.resume(Result.failure(it)) }
  }
}
