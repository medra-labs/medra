package dev.medra.app.phone.screen

import dev.medra.app.settings.ScreenDriverSettings
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Saved dumps of real screens (an emulator on Android 16) read into the list an agent gets. */
class UiDumpTest {
  private fun dump(name: String): String = javaClass.getResource("/screens/$name.xml")!!.readText()

  private fun parse(name: String, settings: ScreenDriverSettings = ScreenDriverSettings()) = UiDump.parse(dump(name), settings)!!

  private fun ParsedScreen.print() = elements.joinToString("\n") { "${it.i} ${it.role.wire} '${it.text}' hint='${it.hint}' ${it.bounds}" }

  @Test
  fun aListIsOneItemPerRowWithItsTitleAndSummary() {
    val s = parse("list")
    assertEquals("com.android.settings", s.pkg)
    assertEquals(1080, s.width)
    assertEquals(2400, s.height)
    val network = s.elements.single { it.text.startsWith("Network & internet") }
    assertEquals(s.print(), ElementRole.Item, network.role)
    assertEquals("Network & internet · Mobile, Wi‑Fi, hotspot", network.text)
    // The words of a row are not listed again on their own.
    assertTrue(s.print(), s.elements.none { it.text == "Mobile, Wi‑Fi, hotspot" })
    // The search bar is a button with its words.
    assertEquals(ElementRole.Button, s.elements.first { it.text == "Search Settings" }.role)
    // A row squeezed to no height at the screen's foot is not shown, so it is not listed.
    assertTrue(s.print(), s.elements.none { it.text.startsWith("Wallpaper") })
    assertEquals(s.elements.indices.toList(), s.elements.map { it.i })
  }

  @Test
  fun aFormListsItsFieldsWithTheirHintsAndItsButtons() {
    val s = parse("form")
    assertEquals("com.google.android.contacts", s.pkg)
    val fields = s.elements.filter { it.role == ElementRole.Field }
    assertEquals(s.print(), 4, fields.size)
    // An empty field shows its hint, not the hint as its text.
    val name = fields.first()
    assertEquals("", name.text)
    assertEquals("Name", name.hint)
    assertEquals("+1", fields[2].text)
    assertTrue(s.print(), s.elements.any { it.role == ElementRole.Button && it.text.contains("Save") })
    assertTrue(s.print(), s.elements.any { it.role == ElementRole.Button && it.text == "Cancel" })
    assertTrue(s.print(), s.elements.any { it.role == ElementRole.Text && it.text == "Create contact" })
  }

  @Test
  fun aDialogIsItsTitleItsMessageAndItsButtons() {
    val s = parse("dialog")
    assertEquals("com.android.settings", s.pkg)
    assertEquals(
      s.print(),
      listOf(ElementRole.Text to "Force stop?", ElementRole.Text to "If you force stop an app, it may misbehave.", ElementRole.Button to "Cancel", ElementRole.Button to "OK"),
      s.elements.map { it.role to it.text },
    )
    val ok = s.elements.last()
    // The button is the clickable view around the word, its whole touch target.
    assertEquals(Bounds(753, 1296, 927, 1440), ok.bounds)
    assertTrue(ok.enabled)
    assertFalse(ok.focused)
  }

  @Test
  fun aReadIsCutAtTheMostItGivesBack() {
    val s = parse("form", ScreenDriverSettings(maxElements = 3, maxTextChars = 6))
    assertEquals(3, s.elements.size)
    assertTrue(s.cut > 0)
    assertTrue(s.elements.all { it.text.length <= 6 })
  }

  @Test
  fun thePhonesOwnReadSaysTheScreenSizeAndWhichNodesAreFields() {
    val xml = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation="0" width="1080" height="2400">
      <node index="0" text="" class="android.widget.FrameLayout" package="org.example" content-desc="" clickable="false" enabled="true" focused="false" bounds="[0,800][1080,1600]">
        <node index="0" text="Hola" class="android.view.View" package="org.example" content-desc="" clickable="true" editable="true" enabled="true" focused="true" password="false" bounds="[40,900][1040,1000]" hint="Escribe" />
      </node></hierarchy>"""
    val s = UiDump.parse(xml)!!
    assertEquals(2400, s.height)
    val field = s.elements.single()
    assertEquals(ElementRole.Field, field.role)
    assertEquals("Hola", field.text)
    assertEquals("Escribe", field.hint)
    assertTrue(field.focused)
  }

  @Test
  fun aSwitchWithoutWordsIsNamedByItsRowAndASliverIsLeftOut() {
    val xml = """<hierarchy rotation="0" width="1080" height="2400">
      <node class="android.widget.FrameLayout" package="com.android.settings" bounds="[0,0][1080,2400]">
        <node class="android.widget.LinearLayout" clickable="true" package="com.android.settings" bounds="[0,1077][1080,1254]">
          <node class="android.widget.TextView" text="Airplane mode" package="com.android.settings" bounds="[240,1130][560,1200]" />
          <node class="android.widget.Switch" checkable="true" clickable="true" text="" package="com.android.settings" bounds="[876,1093][1032,1237]" />
        </node>
        <node class="android.widget.LinearLayout" clickable="true" package="com.android.settings" bounds="[0,360][1080,362]" />
      </node></hierarchy>"""
    val s = UiDump.parse(xml)!!
    assertEquals(listOf(ElementRole.Button to "Airplane mode", ElementRole.Switch to "Airplane mode"), s.elements.map { it.role to it.text })
  }

  @Test
  fun anElementThatCanBeCheckedSaysWhetherItIsAndOnlyThatOneDoes() {
    val xml = """<hierarchy rotation="0" width="1080" height="2400">
      <node class="android.widget.FrameLayout" package="com.android.settings" bounds="[0,0][1080,2400]">
        <node class="android.widget.Switch" checkable="true" checked="true" clickable="true" text="Wi-Fi" package="com.android.settings" bounds="[0,200][1080,350]" />
        <node class="android.widget.CheckBox" checkable="true" checked="false" clickable="true" text="Recordar" package="com.android.settings" bounds="[0,400][1080,550]" />
        <node class="android.widget.Button" clickable="true" text="Guardar" package="com.android.settings" bounds="[0,600][1080,750]" />
      </node></hierarchy>"""
    val elements = UiDump.parse(xml)!!.elements
    assertEquals(listOf(true, false, null), elements.map { it.checked })
    val wire = elements.map { it.json() }
    assertEquals(JsonPrimitive(true), wire[0]["checked"])
    assertEquals(JsonPrimitive(false), wire[1]["checked"])
    assertFalse(wire[2].containsKey("checked"))
  }

  @Test
  fun whatIsNotADumpIsNoScreen() {
    assertNull(UiDump.parse("ERROR: could not get idle state."))
    assertNull(UiDump.parse("<hierarchy rotation=\"0\"></hierarchy>"))
    assertNotNull(UiDump.parse("UI hierchary dumped to: /dev/tty\n" + dump("dialog")))
  }
}
