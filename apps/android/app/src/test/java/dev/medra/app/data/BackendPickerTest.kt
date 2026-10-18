package dev.medra.app.data

import org.junit.Test
import org.junit.Assert.assertEquals

class BackendPickerTest {
  private val urls = listOf("https://tail", "http://local")

  @Test fun theFirstThatAnswersIsUsed() {
    assertEquals("http://local", BackendPicker({ it == "http://local" }).pick(urls))
    assertEquals("https://tail", BackendPicker({ true }).pick(urls))
  }

  @Test fun whenNoneAnswersTheFirstIsReturnedSoTheRequestFailsThere() {
    assertEquals("https://tail", BackendPicker({ false }).pick(urls))
  }

  @Test fun theChoiceIsRememberedUntilItExpires() {
    var clock = 0L
    var calls = 0
    val picker = BackendPicker({ calls++; true }, { clock }, rememberMillis = 1000)
    picker.pick(urls)
    picker.pick(urls)
    assertEquals(1, calls)
    clock = 1001
    picker.pick(urls)
    assertEquals(2, calls)
  }

  @Test fun forgettingMakesTheNextCallProbeAgain() {
    var calls = 0
    val picker = BackendPicker({ calls++; true })
    picker.pick(urls)
    picker.forget()
    picker.pick(urls)
    assertEquals(2, calls)
  }
}
