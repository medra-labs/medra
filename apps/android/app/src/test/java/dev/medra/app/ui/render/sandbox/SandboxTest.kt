package dev.medra.app.ui.render.sandbox

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The walls of a free-form part that do not need a WebView: which requests go out, the page it becomes, the bridge's messages. */
class SandboxTest {
  private val shell = File("../../../packages/contract/sandbox/shell.html").readText()

  @Test
  fun onlyHttpsToAGrantedHostGoesOut() {
    val granted = listOf("api.open-meteo.com")
    assertTrue(SandboxDocument.allows("https://api.open-meteo.com/v1/forecast?x=1", granted))
    assertTrue(SandboxDocument.allows("https://API.open-meteo.com/v1", granted))
    for (url in listOf(
      "http://api.open-meteo.com/v1",
      "https://evil.example/x",
      "https://api.open-meteo.com.evil.example/",
      "https://user:pw@api.open-meteo.com/",
      "https://api.open-meteo.com:8443/",
      "file:///etc/hosts",
      "content://contacts/1",
      "data:text/html,x",
      "javascript:alert(1)",
      "about:blank",
      "not a url",
    )) assertFalse(url, SandboxDocument.allows(url, granted))
    assertFalse(SandboxDocument.allows("https://api.open-meteo.com/", emptyList()))
    // Only the page itself loads as data:, in the main frame; a data: address from inside it does not.
    assertTrue(SandboxDocument.allows("data:text/html;charset=utf-8;base64,PGI+", granted, mainFrame = true))
    assertFalse(SandboxDocument.allows("data:text/html;charset=utf-8;base64,PGI+", granted, mainFrame = false))
    assertFalse(SandboxDocument.allows("https://evil.example/", granted, mainFrame = true))
    assertFalse(SandboxDocument.allowsNavigation("https://api.open-meteo.com/"))
  }

  @Test
  fun thePageCarriesAStrictPolicyThatListsOnlyTheGrantedHosts() {
    val page = SandboxDocument.wrap(shell, "/*css*/", "/*bridge*/", "<b>part</b>", dark = true, reduced = true, lang = "es-ES", granted = listOf("api.open-meteo.com", "not a host"))
    assertTrue(page.contains("connect-src https://api.open-meteo.com;"))
    assertTrue(page.contains("img-src data: blob: https://api.open-meteo.com;"))
    assertTrue(page.contains("default-src 'none'"))
    assertTrue(page.contains("script-src 'unsafe-inline';"))
    assertFalse(page.contains("unsafe-eval"))
    assertFalse(page.contains("not a host"))
    assertTrue(page.contains("data-theme=\"dark\"") && page.contains("data-motion=\"reduced\""))
    assertTrue(page.indexOf("/*bridge*/") < page.indexOf("<b>part</b>"))
    val closed = SandboxDocument.wrap(shell, "", "", "x", false, false, "en", emptyList())
    assertTrue(closed.contains("connect-src 'none';"))
  }

  @Test
  fun theAppsColourIsThePartsDataHueAfterMedrasStylesheet() {
    val hue = AppHue.of(Json.parseToJsonElement("""{"name": "green", "light": "#5a9f6e", "dark": "#7dbf90"}""").jsonObject)
    val light = SandboxDocument.wrap(shell, "/*css*/", "", "x", dark = false, reduced = false, lang = "es", granted = emptyList(), hue = hue)
    val dark = SandboxDocument.wrap(shell, "/*css*/", "", "x", dark = true, reduced = false, lang = "es", granted = emptyList(), hue = hue)
    assertTrue(light.indexOf("/*css*/") < light.indexOf("--data: #5a9f6e;"))
    assertTrue(dark.contains("--data: #7dbf90;") && !dark.contains("#5a9f6e"))
    // Anything but a plain #rrggbb is left out, so a colour can never carry CSS of its own.
    assertEquals("", SandboxDocument.hueCss(AppHue("red; } body { display: none", "#000000"), dark = false))
    assertEquals("", SandboxDocument.hueCss(null, dark = true))
    assertNull(AppHue.of(JsonObject(mapOf("light" to JsonPrimitive("#ffffff")))))
  }

  @Test
  fun theHostsOfAPartAreItsNetworkTools() {
    assertEquals(listOf("api.open-meteo.com"), SandboxDocument.hostsOf(listOf("app_data", "network:API.open-meteo.com", "network:api.open-meteo.com")))
  }

  @Test
  fun aMessageIsReadOnlyWhenItIsOneTheBridgeSends() {
    val call = BridgeProtocol.read("""{"id": 3, "op": "tool", "args": {"name": "app_data"}}""")!!
    assertEquals(3L, call.id)
    assertEquals("tool", call.op)
    assertNull(BridgeProtocol.read("not json"))
    assertNull(BridgeProtocol.read("""{"op": "tool"}"""))
    assertNull(BridgeProtocol.read("x".repeat(50), maxChars = 10))
  }

  @Test
  fun theContextCarriesTheVariablesAndHowThePhoneIsSet() {
    val ctx = BridgeProtocol.context(JsonObject(mapOf("app" to JsonPrimitive("agua"))), mapOf("mood" to 3.0, "acts" to listOf("Deporte")), dark = false, reduced = true, sound = false, locale = "es-ES")
    assertEquals("3", ctx["vars"]!!.jsonObject["mood"].toString())
    assertEquals("light", (ctx["theme"] as JsonPrimitive).content)
    assertEquals("es", (ctx["lang"] as JsonPrimitive).content)
    assertEquals(3.0, BridgeProtocol.fromJson(Json.parseToJsonElement("3")))
    assertEquals(listOf("a", true), BridgeProtocol.fromJson(Json.parseToJsonElement("""["a", true]""")))
  }

  @Test
  fun anAnswerKeptWithTheAppIsReadAsAGrant() {
    val ctx = Json.parseToJsonElement("""{"grants": [{"tool": "network:api.open-meteo.com", "permission": "allow"}]}""").jsonObject
    assertEquals(mapOf("network:api.open-meteo.com" to "allow"), grantsOf(ctx))
  }
}
