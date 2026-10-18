package dev.medra.app.ui.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ToastQueueTest {
  private fun toast(id: Long) = Toast(id, "toast $id")
  private fun ToastQueue.ids() = displayed.map { it.id }

  @Test fun `the first toast is on screen at once`() {
    val q = ToastQueue()
    q.show(toast(1))
    assertNull(q.sync(0))
    assertEquals(listOf(1L), q.ids())
  }

  @Test fun `the next toast waits until the one before has nearly arrived`() {
    val q = ToastQueue(entryGapMillis = 300)
    q.show(toast(1))
    q.sync(0)
    q.show(toast(2))
    assertEquals(300L, q.sync(100))
    assertEquals(listOf(1L), q.ids())
    assertNull(q.sync(300))
    assertEquals(listOf(1L, 2L), q.ids())
  }

  @Test fun `a toast never comes in over one that is leaving`() {
    val q = ToastQueue(entryGapMillis = 300, exitMillis = 460)
    q.show(toast(1))
    q.sync(0)
    q.show(toast(2))
    q.sync(0)
    q.sync(300)
    q.show(toast(3))
    q.sync(400)
    q.dismiss(1)
    // Toast 3 has to wait for toast 1 to fade and fold away.
    assertEquals(1420L, q.sync(960))
    assertEquals(listOf(2L), q.ids())
    assertNull(q.sync(1420))
    assertEquals(listOf(2L, 3L), q.ids())
  }

  @Test fun `past the cap the oldest is retired and the new one does not wait for it`() {
    val q = ToastQueue(max = 2, entryGapMillis = 300)
    q.show(toast(1)); q.sync(0)
    q.show(toast(2)); q.sync(300)
    q.show(toast(3))
    assertNull(q.sync(600))
    assertEquals(listOf(2L, 3L), q.ids())
  }

  @Test fun `a toast that is dismissed before its turn never shows`() {
    val q = ToastQueue()
    q.show(toast(1)); q.sync(0)
    q.show(toast(2))
    q.dismiss(2)
    assertNull(q.sync(50))
    assertEquals(listOf(1L), q.ids())
  }
}
