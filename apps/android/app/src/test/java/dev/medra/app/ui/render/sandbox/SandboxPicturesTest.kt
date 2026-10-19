package dev.medra.app.ui.render.sandbox

import dev.medra.app.data.Lookup
import dev.medra.app.data.PictureFinder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A part's picture (medra.image, data-find): found by the backend, fetched by the phone, handed over as a data: address. */
@RunWith(RobolectricTestRunner::class)
class SandboxPicturesTest {
  private val found = Lookup.Found("https://img.example/full.jpg", "https://img.example/thumb.jpg", null)

  @Test
  fun theSmallPictureIsTriedFirstAndOnlyHttpsLinksAreFetched() {
    assertEquals(listOf("https://img.example/thumb.jpg", "https://img.example/full.jpg"), SandboxPictures.candidates(found))
    assertEquals(listOf("https://img.example/full.jpg"), SandboxPictures.candidates(Lookup.Found("https://img.example/full.jpg", "http://img.example/t.jpg", null)))
    assertEquals(emptyList<String>(), SandboxPictures.candidates(Lookup.Missing))
  }

  @Test
  fun aPictureBecomesADataAddressAndAnythingElseIsNoPicture() {
    assertTrue(SandboxPictures.dataUrl(byteArrayOf(1, 2, 3), "image/jpeg; charset=x", 10)!!.startsWith("data:image/jpeg;base64,"))
    assertNull(SandboxPictures.dataUrl(byteArrayOf(1, 2, 3), "text/html", 10))
    assertNull(SandboxPictures.dataUrl(ByteArray(11), "image/png", 10))
    assertNull(SandboxPictures.dataUrl(ByteArray(0), "image/png", 10))
  }

  @Test
  fun aFailedFetchFallsBackToTheFullPictureAndAMissIsNull() = runBlocking {
    val finder = PictureFinder { _, _ -> found }
    val tried = mutableListOf<String>()
    val url = SandboxPictures.find(finder, "Kakashi Hatake", "square", 100) { link, _ ->
      tried += link
      if (link.endsWith("thumb.jpg")) null else byteArrayOf(9) to "image/png"
    }
    assertEquals(listOf("https://img.example/thumb.jpg", "https://img.example/full.jpg"), tried)
    assertTrue(url!!.startsWith("data:image/png;base64,"))
    assertNull(SandboxPictures.find(PictureFinder { _, _ -> Lookup.Missing }, "nada", null, 100) { _, _ -> error("not fetched") })
    assertNull(SandboxPictures.find(null, "Kakashi", null, 100))
  }
}
