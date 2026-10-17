package dev.medra.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class PlainDetailTest {
  @Test
  fun onlyTheValuesAreShownOnePerLine() {
    assertEquals("gimnasio\nViernes 8:00 yoga", plainDetail("name: gimnasio\ncontent: Viernes 8:00 yoga"))
  }

  @Test
  fun aColonInsideAValueStays() {
    assertEquals("Meet at 8: sharp", plainDetail("note: Meet at 8: sharp"))
  }

  @Test
  fun aLineWithoutAKeyIsKeptAndBlankOnesGo() {
    assertEquals("one\ntwo", plainDetail("text: one\n\ntwo"))
  }
}
