package dev.medra.app.phone

import dev.medra.app.data.AskCard
import dev.medra.app.data.AskCards
import dev.medra.app.data.CardAnswer
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The phone's side of the capabilities (services/tests/test_capabilities.py has the server's): one rule over every
 * capability, every kind of caller and every answer the server gives, the arguments read the same for an app and an
 * agent, and what an agent's call answers.
 */
class CapabilitiesTest {
  private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

  @Test
  fun oneRuleOverEveryCapabilityCallerAndAnswer() {
    // What the server's row for cap:<id> says (null: not declared, or the server could not be asked).
    val answers = listOf(
      CapGrant("allow"),
      CapGrant("ask", title = "Leyendo una foto"),
      CapGrant("deny", "denied"),
      CapGrant("deny", "unavailable"),
      null,
    )
    for (capability in Capability.entries) for (caller in CapCaller.entries) for (grant in answers) {
      val verdict = capabilityAllowed(caller, capability.id, grant)
      val expected: CapVerdict = when (caller) {
        // A part in a chat answer has no app to hold a grant.
        CapCaller.Chat -> CapVerdict.Refused(CapError.DENIED)
        // The server asked the phone only once it allowed the agent.
        CapCaller.Agent -> if (capability.here) CapVerdict.Go else CapVerdict.Refused(CapError.UNAVAILABLE)
        CapCaller.App -> when (grant?.permission) {
          "allow" -> if (capability.here) CapVerdict.Go else CapVerdict.Refused(CapError.UNAVAILABLE)
          "ask" -> if (capability.here) CapVerdict.Ask("Leyendo una foto") else CapVerdict.Refused(CapError.UNAVAILABLE)
          // Off, not declared and Nunca read the same; only a host that cannot do it says unavailable.
          else -> CapVerdict.Refused(if (grant?.error == "unavailable") CapError.UNAVAILABLE else CapError.DENIED)
        }
      }
      assertEquals("$capability $caller $grant", expected, verdict)
    }
    // An id no capability has is denied for everyone.
    for (caller in CapCaller.entries) assertEquals(CapVerdict.Refused(CapError.DENIED), capabilityAllowed(caller, "fly", CapGrant("allow")))
    // This build does every capability the server names.
    assertEquals(Capability.entries.toSet(), Capability.entries.filter { it.here }.toSet())
    assertEquals(Capability.Listen, Capability.ofKey("cap:listen"))
    assertEquals(Capability.Translate, Capability.ofKey("cap:translate"))
    assertEquals(Capability.Ocr, Capability.ofKey("cap:ocr"))
    assertNull(Capability.ofKey("ocr"))
  }

  @Test
  fun speakReadsTheCallThenThePersonsSettingsThenThePhonesLanguage() {
    val spanish = Locale.forLanguageTag("es-ES")
    val options = json("""{"language":"","rate":1.5,"pitch":1.0,"max_chars":20}""")
    val table = listOf(
      // args, options, the request or the code it fails with
      Triple("""{"text":"Hola"}""", options, SpeakRequest("Hola", "es-ES", 1.5f, 1.0f)),
      Triple("""{"text":" Hola ","language":"en-GB","rate":0.5,"pitch":2}""", options, SpeakRequest("Hola", "en-GB", 0.5f, 2.0f)),
      Triple("""{"text":"Hola"}""", json("""{"language":"pt-BR"}"""), SpeakRequest("Hola", "pt-BR", 1.0f, 1.0f)),
      Triple("""{"text":""}""", options, null),
      Triple("""{}""", options, null),
      Triple("""{"text":"una frase de más de veinte letras"}""", options, null),
      Triple("""{"text":"Hola","language":"español!"}""", options, null),
      Triple("""{"text":"Hola","rate":9}""", options, null),
      Triple("""{"text":"Hola","pitch":"alto"}""", options, null),
    )
    for ((args, opts, expected) in table) {
      val (request, bad) = CapArgs.speak(json(args), opts, spanish)
      assertEquals(args, expected, request)
      if (expected == null) assertEquals(args, CapError.INVALID, bad?.code) else assertNull(args, bad)
    }
  }

  @Test
  fun listenReadsTheCallThenThePersonsSettingsThenThePhonesLanguage() {
    val spanish = Locale.forLanguageTag("es-ES")
    val settings = dev.medra.app.settings.CapabilitySettings(listenAlternatives = 3, listenPromptChars = 10)
    val table = listOf(
      Triple("""{}""", json("""{"mode":"dialog","language":"","max_seconds":60}"""), ListenRequest("es-ES", null, 3, "dialog")),
      Triple("""{"language":"en-US","prompt":" Di algo "}""", json("""{"mode":"dialog"}"""), ListenRequest("en-US", "Di algo", 3, "dialog")),
      Triple("""{}""", json("""{"language":"pt-BR","mode":"live"}"""), ListenRequest("pt-BR", null, 3, "live")),
      Triple("""{"prompt":""}""", json("""{}"""), ListenRequest("es-ES", null, 3, "dialog")),
      Triple("""{"language":"español!"}""", json("""{}"""), null),
      Triple("""{"prompt":"una frase demasiado larga"}""", json("""{}"""), null),
      Triple("""{"prompt":5}""", json("""{}"""), null),
    )
    for ((args, opts, expected) in table) {
      val (request, bad) = CapArgs.listen(json(args), opts, settings, spanish)
      assertEquals(args, expected, request)
      if (expected == null) assertEquals(args, CapError.INVALID, bad?.code) else assertNull(args, bad)
    }
  }

  @Test
  fun whatTheSpeechDialogAnswersBecomesTheContractsShape() {
    val table = listOf(
      // result code, results, what the call answers
      Triple(android.app.Activity.RESULT_OK, listOf("hola", " ola ", ""), json("""{"done":true,"result":{"text":"hola","alternatives":["ola"],"language":"es-ES"}}""")),
      Triple(android.app.Activity.RESULT_OK, null, json("""{"done":true,"result":{"text":"","alternatives":[],"language":"es-ES"}}""")),
      Triple(android.speech.RecognizerIntent.RESULT_NO_MATCH, null, json("""{"done":true,"result":{"text":"","alternatives":[],"language":"es-ES"}}""")),
      Triple(android.app.Activity.RESULT_CANCELED, null, json("""{"done":false,"why":"cancelled","error":"the speech dialog was closed"}""")),
      Triple(android.speech.RecognizerIntent.RESULT_NETWORK_ERROR, null, json("""{"done":false,"why":"failed","error":"the speech recognizer needs a network it could not reach"}""")),
      Triple(android.speech.RecognizerIntent.RESULT_AUDIO_ERROR, null, json("""{"done":false,"why":"failed","error":"the microphone could not be used"}""")),
      Triple(42, null, json("""{"done":false,"why":"failed","error":"the speech recognizer stopped with error 42"}""")),
    )
    for ((code, results, expected) in table) {
      assertEquals("$code", expected, AskCards.json(CardAnswer.Phone(PhoneCapabilities.result(PhoneListen.heard(code, results, "es-ES")))))
    }
  }

  @Test
  fun translateReadsTheCallThenThePersonsSettingsThenThePhonesLanguage() {
    val spanish = Locale.forLanguageTag("es-ES")
    val options = json("""{"wifi_only":true,"max_chars":20}""")
    val table = listOf(
      Triple("""{"text":"Hello","to":"es"}""", options, TranslateRequest("Hello", null, "es", true)),
      Triple("""{"text":" Hello ","to":"en-GB","from":"ES"}""", options, TranslateRequest("Hello", "es", "en", true)),
      Triple("""{"text":"Hello"}""", json("""{"wifi_only":false}"""), TranslateRequest("Hello", null, "es", false)),
      Triple("""{"text":"Hello","to":"es"}""", json("""{}"""), TranslateRequest("Hello", null, "es", true)),
      Triple("""{"text":"","to":"es"}""", options, null),
      Triple("""{"to":"es"}""", options, null),
      Triple("""{"text":"una frase de más de veinte letras","to":"en"}""", options, null),
      Triple("""{"text":"Hello","to":"inglés!"}""", options, null),
      Triple("""{"text":"Hello","to":"es","from":3}""", options, null),
    )
    for ((args, opts, expected) in table) {
      val (request, bad) = CapArgs.translate(json(args), opts, spanish)
      assertEquals(args, expected, request)
      if (expected == null) assertEquals(args, CapError.INVALID, bad?.code) else assertNull(args, bad)
    }
  }

  @Test
  fun aMissingLanguageDownloadsOnlyWhereThePersonAllowed() {
    // missing, wifi_only, on Wi-Fi: whether the call goes on
    val table = mapOf(
      Triple(false, true, false) to true,
      Triple(false, true, true) to true,
      Triple(false, false, false) to true,
      Triple(true, true, true) to true,
      Triple(true, false, false) to true,
      Triple(true, false, true) to true,
      Triple(true, true, false) to false,
    )
    for ((case, expected) in table) assertEquals("$case", expected, PhoneTranslate.mayGo(case.first, case.second, case.third))
    assertEquals(json("""{"text":"Hola","from":"en","to":"es"}"""), PhoneTranslate.shape("Hola", "en", "es"))
  }

  @Test
  fun ocrTakesADataUrlOrOpensThePicker() {
    val options = json("""{"script":"latin","max_chars":50}""")
    val (picker, none) = CapArgs.ocr(json("""{"prompt":"El tique"}"""), options)
    assertNull(none)
    assertNull(picker!!.image)
    assertEquals("El tique", picker.prompt)
    assertEquals(50, picker.maxChars)
    val (given, _) = CapArgs.ocr(json("""{"image":"data:image/png;base64,iVBORw0KGgo="}"""), options)
    assertEquals(8, given!!.image!!.size)
    for (bad in listOf(""""https://example.com/a.png"""", """"data:text/plain;base64,aGk="""", "12", """"data:image/png;base64,"""")) {
      val (request, failed) = CapArgs.ocr(json("""{"image":$bad}"""), options)
      assertNull(bad, request)
      assertEquals(bad, CapError.INVALID, failed?.code)
    }
    // A picture past the limit is refused before it is decoded.
    val (big, tooBig) = CapArgs.ocr(json("""{"image":"data:image/png;base64,${"A".repeat(400)}"}"""), options, dev.medra.app.settings.CapabilitySettings(maxImageBytes = 100))
    assertNull(big)
    assertEquals(CapError.INVALID, tooBig?.code)
  }

  @Test
  fun aReadingNeverGivesBackMoreThanThePersonAllowed() {
    val blocks = listOf("Pan" to PhoneOcr.Box(1, 2, 3, 4), "Leche entera" to null, "Total 5,40" to PhoneOcr.Box(0, 0, 10, 2))
    val shaped = PhoneOcr.shape("Pan\nLeche entera\nTotal 5,40", blocks, 16)
    assertEquals(JsonPrimitive("Pan\nLeche entera"), shaped["text"])
    assertEquals(
      json("""{"text":"Pan\nLeche entera","blocks":[{"text":"Pan","box":{"x":1,"y":2,"width":3,"height":4}},{"text":"Leche entera"}]}"""),
      shaped,
    )
  }

  @Test
  fun anAgentsCallAnswersWithWhatCameBackOrWhy() {
    val action = PhoneAction.of(json("""{"action":"ocr","params":{"prompt":"El tique"},"title":"Leer una foto","options":{"script":"latin","max_chars":100}}"""))
    assertNotNull(action)
    assertEquals(json("""{"script":"latin","max_chars":100}"""), action!!.options)
    val card = AskCard.Phone(action)
    val read = PhoneCapabilities.result(CapResult.Done(json("""{"text":"Pan","blocks":[]}""")))
    // As services/src/medra/tools/phone.py reads it: {done: true, result} or {done: false, why, error}.
    assertEquals(json("""{"done":true,"result":{"text":"Pan","blocks":[]}}"""), AskCards.json(CardAnswer.Phone(read)))
    val cancelled = PhoneCapabilities.result(CapResult.Failed(CapError.CANCELLED, "no photo was picked"))
    assertEquals(json("""{"done":false,"why":"cancelled","error":"no photo was picked"}"""), AskCards.json(CardAnswer.Phone(cancelled)))
    // Read back from the log, the answer is the same.
    assertEquals(CardAnswer.Phone(read), AskCards.answer(card, AskCards.json(CardAnswer.Phone(read))))
  }
}
