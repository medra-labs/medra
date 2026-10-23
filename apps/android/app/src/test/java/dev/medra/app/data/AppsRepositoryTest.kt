package dev.medra.app.data

import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Test

class AppsRepositoryTest {
  @Test
  fun anAppThatDisappearsWhileTheListIsReadIsLeftOut() {
    val entries = appEntries(listOf("b", "gone", "a")) { name -> if (name == "gone") throw PackageManager.NameNotFoundException(name) else AppEntry(name.uppercase(), "pkg.$name") }
    assertEquals(listOf("A", "B"), entries.map { it.label })
  }

  @Test
  fun anAppListedTwiceShowsOnce() {
    assertEquals(1, appEntries(listOf(1, 2)) { AppEntry("Maps", "same") }.size)
  }

  @Test
  fun namesSortAsTheLanguageSortsWordsWithAccentsAndCapitalsInPlace() {
    val names = listOf("Contactos", "Cámara", "ajustes", "Zoom", "Éxito", "calendario")
    val sorted = names.map { AppEntry(it, it) }.sortedWith(labelOrder(java.util.Locale.forLanguageTag("es-ES"))).map { it.label }
    assertEquals(listOf("ajustes", "calendario", "Cámara", "Contactos", "Éxito", "Zoom"), sorted)
  }
}
