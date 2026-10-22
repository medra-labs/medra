package dev.medra.app.ui.connection

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

/** A zoomed picture of the release notes moves only as far as it grew, so it never slides off and leaves black. */
class PictureViewerTest {
  private val screen = IntSize(1000, 2000)

  @Test
  fun atItsOwnSizeAPictureDoesNotMove() {
    val still = clampPan(Offset(300f, -500f), screen, 1f)
    assertEquals(0f, still.x, 0f)
    assertEquals(0f, still.y, 0f)
  }

  @Test
  fun zoomedItMovesUpToHalfOfWhatItGrewEachWay() {
    // At 2.5 times it is 1.5 screens wider and taller: 750 and 1500 each way.
    assertEquals(Offset(750f, 1500f), panLimit(screen, 2.5f))
    assertEquals(Offset(750f, -1500f), clampPan(Offset(9000f, -9000f), screen, 2.5f))
    assertEquals(Offset(-200f, 100f), clampPan(Offset(-200f, 100f), screen, 2.5f))
  }
}
