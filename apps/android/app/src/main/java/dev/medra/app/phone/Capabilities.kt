package dev.medra.app.phone

import android.content.Context
import dev.medra.app.settings.CapabilitySettings
import java.util.Locale
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * What the phone can do with a small model of its own, for an app's part (`medra.ocr`) and for an agent (`phone_ocr`), as
 * the server's contract names them (services/src/medra/capabilities.py, services/skills/app-maker/references/bridge.md).
 * [here] says whether this build of the phone does it at all; one it does not fails as unavailable.
 */
enum class Capability(val id: String, val icon: String, val here: Boolean) {
  Ocr("ocr", "scan-text", true),
  Listen("listen", "mic", true),
  Speak("speak", "volume-2", true),
  Translate("translate", "languages", true);

  /** The grant an app or an agent keeps for it, and how an app's parts declare it. */
  val key: String get() = "$KEY$id"

  companion object {
    const val KEY = "cap:"

    fun of(id: String?): Capability? = entries.firstOrNull { it.id == id }

    /** The capability a grant names: `cap:ocr` is ocr. */
    fun ofKey(key: String): Capability? = key.takeIf { it.startsWith(KEY) }?.let { of(it.removePrefix(KEY)) }
  }
}

/** How a call fails, as the bridge rejects it (`error.code`) and the phone answers an agent (`why`). */
object CapError {
  const val DENIED = "denied"
  const val UNAVAILABLE = "unavailable"
  const val CANCELLED = "cancelled"
  const val INVALID = "invalid"
  const val FAILED = "failed"

  val all = setOf(DENIED, UNAVAILABLE, CANCELLED, INVALID, FAILED)
}

/** Who calls a capability on the phone: an app's part, an agent (through the conversation), or a part in a chat answer. */
enum class CapCaller { App, Agent, Chat }

/**
 * What the server says of one capability for one app: the row named `cap:<id>` of `GET /apps/{id}/tools` (its [permission]
 * now, the [error] a refusal reads as, and its [title] in the app's language) and how the person set it ([options], from
 * `GET /capabilities`).
 */
data class CapGrant(val permission: String, val error: String? = null, val title: String = "", val options: JsonObject = JsonObject(emptyMap()))

/** Whether a call may go on: now, after asking the person, or not at all, with the code it fails with. */
sealed interface CapVerdict {
  data object Go : CapVerdict
  data class Ask(val title: String) : CapVerdict
  data class Refused(val code: String) : CapVerdict
}

/**
 * The one rule for whether a capability call goes on here, for every kind of caller. The server decides who may
 * (capabilities.decide): an app's part reads that decision in [grant]; an agent's call reaches the phone only once the
 * server allowed it; a part in a chat answer has no app to hold a grant, so it may not. A capability that is off, not
 * declared or refused reads as denied, so a part cannot tell them apart. Only then does the phone say whether it can do
 * it at all, so a part that is refused learns nothing about the phone.
 */
fun capabilityAllowed(caller: CapCaller, id: String, grant: CapGrant?, features: dev.medra.app.features.FeatureStates = dev.medra.app.features.FeatureStates.Unknown): CapVerdict {
  val capability = Capability.of(id) ?: return CapVerdict.Refused(CapError.DENIED)
  // A capability the server lists as off (`GET /features`) is denied like any other refusal.
  if (!dev.medra.app.features.pieceOn(dev.medra.app.features.PhonePiece.of(capability), features)) return CapVerdict.Refused(CapError.DENIED)
  val verdict = when (caller) {
    CapCaller.Chat -> CapVerdict.Refused(CapError.DENIED)
    CapCaller.Agent -> CapVerdict.Go
    CapCaller.App -> when (grant?.permission) {
      "allow" -> CapVerdict.Go
      "ask" -> CapVerdict.Ask(grant.title.ifBlank { capability.id })
      // The server says unavailable only for a host that cannot do it; anything else it refuses is denied.
      else -> CapVerdict.Refused(if (grant?.error == CapError.UNAVAILABLE) CapError.UNAVAILABLE else CapError.DENIED)
    }
  }
  if (verdict is CapVerdict.Refused || capability.here) return verdict
  return CapVerdict.Refused(CapError.UNAVAILABLE)
}

/** What came of a capability call: its result as the contract shapes it, or why there is none. */
sealed interface CapResult {
  data class Done(val value: JsonObject) : CapResult
  data class Failed(val code: String, val message: String) : CapResult
}

/** What a reading needs: the picture handed in as a data: address ([image], null opens the picker) and what to show meanwhile. */
data class OcrRequest(val image: ByteArray?, val prompt: String?, val maxChars: Int, val script: String)

/** What reading aloud needs: the text, the voice's language tag, its rate and pitch. */
data class SpeakRequest(val text: String, val language: String, val rate: Float, val pitch: Float)

/**
 * What listening needs: the language to listen for, what to show meanwhile, how many readings to give back, and the
 * [mode] the person set. Only the system's dialog is built; `live` listens through it too (docs/DECISIONS.md).
 */
data class ListenRequest(val language: String, val prompt: String?, val alternatives: Int, val mode: String)

/** What translating needs: the text, its language ([from], null for the phone to find it), the language to translate into, and whether a missing language waits for Wi-Fi. */
data class TranslateRequest(val text: String, val from: String?, val to: String, val wifiOnly: Boolean)

/**
 * Reads a call's arguments the same way for an app and an agent: what the caller passed wins, then the person's settings
 * ([options], `capabilities.<id>` without `on`), then the phone's language. Arguments that cannot be used fail as invalid,
 * with what is wrong.
 */
object CapArgs {
  private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
  private fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
  private fun present(o: JsonObject, key: String): Boolean = o[key] != null && o[key] !is JsonNull

  private val LANGUAGE = Regex("^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*$")
  private val DATA_URL = Regex("^data:image/[A-Za-z0-9.+-]+;base64,(.*)$", RegexOption.DOT_MATCHES_ALL)

  private fun invalid(message: String) = CapResult.Failed(CapError.INVALID, message)

  fun ocr(args: JsonObject, options: JsonObject, settings: CapabilitySettings = CapabilitySettings()): Pair<OcrRequest?, CapResult.Failed?> {
    val maxChars = options.number("max_chars")?.toInt()?.takeIf { it > 0 } ?: 20_000
    val script = options.text("script")?.ifBlank { null } ?: "latin"
    val prompt = args.text("prompt")?.trim()?.ifBlank { null }
    if (!present(args, "image")) return OcrRequest(null, prompt, maxChars, script) to null
    val raw = args.text("image") ?: return null to invalid("image must be a data: URL of a picture")
    val body = DATA_URL.find(raw.trim())?.groupValues?.get(1) ?: return null to invalid("image must be a data: URL of a picture")
    // Base64 is four characters for three bytes: a body past the limit is refused before it is decoded.
    if (body.length.toLong() * 3 / 4 > settings.maxImageBytes) return null to invalid("the picture is larger than ${settings.maxImageBytes} bytes")
    val bytes = runCatching { java.util.Base64.getMimeDecoder().decode(body) }.getOrNull()?.takeIf { it.isNotEmpty() }
      ?: return null to invalid("the picture is not valid base64")
    return OcrRequest(bytes, prompt, maxChars, script) to null
  }

  fun speak(args: JsonObject, options: JsonObject, locale: Locale = Locale.getDefault()): Pair<SpeakRequest?, CapResult.Failed?> {
    val text = args.text("text")?.trim()?.ifBlank { null } ?: return null to invalid("say what to read aloud")
    val max = options.number("max_chars")?.toInt()?.takeIf { it > 0 } ?: 4_000
    if (text.length > max) return null to invalid("the text is longer than $max characters")
    val language = when {
      present(args, "language") -> args.text("language")?.trim()?.takeIf { LANGUAGE.matches(it) } ?: return null to invalid("language must be a code such as es-ES")
      else -> options.text("language")?.trim()?.takeIf { LANGUAGE.matches(it) } ?: locale.toLanguageTag()
    }
    fun scale(key: String): Pair<Float?, CapResult.Failed?> {
      if (present(args, key)) {
        val v = args.number(key)?.takeIf { it in 0.25..4.0 } ?: return null to invalid("$key must be a number from 0.25 to 4")
        return v.toFloat() to null
      }
      return (options.number(key)?.takeIf { it in 0.25..4.0 } ?: 1.0).toFloat() to null
    }
    val (rate, badRate) = scale("rate")
    if (badRate != null) return null to badRate
    val (pitch, badPitch) = scale("pitch")
    if (badPitch != null) return null to badPitch
    return SpeakRequest(text, language, rate!!, pitch!!) to null
  }

  fun listen(args: JsonObject, options: JsonObject, settings: CapabilitySettings = CapabilitySettings(), locale: Locale = Locale.getDefault()): Pair<ListenRequest?, CapResult.Failed?> {
    val language = when {
      present(args, "language") -> args.text("language")?.trim()?.takeIf { LANGUAGE.matches(it) } ?: return null to invalid("language must be a code such as es-ES")
      else -> options.text("language")?.trim()?.takeIf { LANGUAGE.matches(it) } ?: locale.toLanguageTag()
    }
    val prompt = when {
      present(args, "prompt") -> args.text("prompt")?.trim() ?: return null to invalid("prompt must be a few words")
      else -> null
    }
    if (prompt != null && prompt.length > settings.listenPromptChars) return null to invalid("the prompt is longer than ${settings.listenPromptChars} characters")
    val mode = options.text("mode")?.trim()?.ifBlank { null } ?: settings.listenMode
    return ListenRequest(language, prompt?.ifBlank { null }, settings.listenAlternatives, mode) to null
  }

  /**
   * A language code as the translator takes it: the language alone, lower case (`en-GB` is `en`). Null when it is not a
   * code at all.
   */
  fun translateCode(raw: String?): String? = raw?.trim()?.takeIf { LANGUAGE.matches(it) }?.substringBefore('-')?.lowercase(Locale.ROOT)

  fun translate(args: JsonObject, options: JsonObject, locale: Locale = Locale.getDefault()): Pair<TranslateRequest?, CapResult.Failed?> {
    val text = args.text("text")?.trim()?.ifBlank { null } ?: return null to invalid("say what to translate")
    val max = options.number("max_chars")?.toInt()?.takeIf { it > 0 } ?: 5_000
    if (text.length > max) return null to invalid("the text is longer than $max characters")
    val to = when {
      present(args, "to") -> translateCode(args.text("to")) ?: return null to invalid("to must be a code such as en")
      else -> translateCode(locale.toLanguageTag()) ?: return null to invalid("say which language to translate into")
    }
    val from = when {
      present(args, "from") -> translateCode(args.text("from")) ?: return null to invalid("from must be a code such as es")
      else -> null
    }
    val wifiOnly = (options["wifi_only"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull() ?: true
    return TranslateRequest(text, from, to, wifiOnly) to null
  }
}

/**
 * Does a capability call on this phone, for an app's part and for an agent alike: reads the arguments ([CapArgs]), then
 * reads the photo, listens, speaks or translates. [owner] is who asked, so a part that goes away stops only its own voice.
 */
object PhoneCapabilities {
  suspend fun run(context: Context, capability: Capability, args: JsonObject, options: JsonObject, owner: Any? = null, settings: CapabilitySettings = CapabilitySettings()): CapResult =
    when (capability) {
      Capability.Ocr -> {
        val (request, bad) = CapArgs.ocr(args, options, settings)
        bad ?: PhoneOcr.read(context, request!!, settings)
      }
      Capability.Speak -> {
        val (request, bad) = CapArgs.speak(args, options)
        bad ?: PhoneSpeech.speak(context, request!!, owner, settings)
      }
      Capability.Listen -> {
        val (request, bad) = CapArgs.listen(args, options, settings)
        bad ?: PhoneListen.listen(context, request!!, settings)
      }
      Capability.Translate -> {
        val (request, bad) = CapArgs.translate(args, options)
        bad ?: PhoneTranslate.translate(context, request!!, settings)
      }
    }

  /** What an agent's call came to, as the server reads a phone action's answer (`{done, result}` or `{done: false, why, error}`). */
  fun result(outcome: CapResult): PhoneResult = when (outcome) {
    is CapResult.Done -> PhoneResult(true, result = outcome.value)
    is CapResult.Failed -> PhoneResult(false, outcome.code, error = outcome.message)
  }

  /** An agent's capability action ([action]), allowed by the server already, done here. */
  suspend fun perform(context: Context, capability: Capability, action: PhoneAction): PhoneResult =
    when (val verdict = capabilityAllowed(CapCaller.Agent, capability.id, null, dev.medra.app.features.Features.now)) {
      is CapVerdict.Refused -> PhoneResult(false, verdict.code, error = verdict.code)
      else -> result(run(context, capability, action.params, action.options, owner = action))
    }
}

