package dev.medra.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationTest {
  @Test fun `pop removes the top entry`() {
    val stack = mutableListOf("home", "chat")
    assertTrue(stack.pop())
    assertEquals(listOf("home"), stack)
  }

  @Test fun `pop never removes the last entry, so a second back in a row is harmless`() {
    val stack = mutableListOf("home", "chat")
    stack.pop()
    assertFalse(stack.pop())
    assertEquals(listOf("home"), stack)
  }
}
