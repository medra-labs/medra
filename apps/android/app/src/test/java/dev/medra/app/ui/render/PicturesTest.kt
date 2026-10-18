package dev.medra.app.ui.render

import dev.medra.app.settings.ImageSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PicturesTest {
  @Test
  fun anHttpsLinkIsFetched() {
    assertEquals("https://example.com/a.jpg?w=640", safeImageUrl("https://example.com/a.jpg?w=640"))
    assertEquals("https://example.com/a.jpg", safeImageUrl("  https://example.com/a.jpg "))
  }

  @Test
  fun anythingElseCountsAsNoPicture() {
    val bad = listOf(null, "", "  ", "http://example.com/a.jpg", "file:///etc/hosts", "data:image/png;base64,AAAA", "javascript:alert(1)", "example.com/a.jpg", "https://", "https:///a.jpg", "https://user:pw@example.com/a.jpg", "https://exa mple.com/a.jpg", "ht")
    bad.forEach { assertNull("$it", safeImageUrl(it)) }
  }

  @Test
  fun aLinkLongerThanTheSettingIsNotFetched() {
    val long = "https://example.com/" + "a".repeat(100)
    assertNull(safeImageUrl(long, ImageSettings(maxUrlLength = 50)))
    assertEquals(long, safeImageUrl(long))
  }

  @Test
  fun thePhotoStaysUnderThePictureAndIsAllThatShowsWhenItFails() {
    val url = "https://example.com/a.jpg"
    assertEquals(Layers(photo = true, remote = true), layersFor(url, hasPhoto = true, state = LoadState.Loading))
    assertEquals(Layers(photo = true, remote = true), layersFor(url, hasPhoto = true, state = LoadState.Loaded))
    assertEquals(Layers(photo = true, remote = false), layersFor(url, hasPhoto = true, state = LoadState.Failed))
  }

  @Test
  fun withNoPhotoAFailureLeavesThePlainTone() {
    val url = "https://example.com/a.jpg"
    assertEquals(Layers(photo = false, remote = true), layersFor(url, hasPhoto = false, state = LoadState.Loading))
    assertEquals(Layers(photo = false, remote = false), layersFor(url, hasPhoto = false, state = LoadState.Failed))
  }

  @Test
  fun aBadLinkFallsBackToThePhotoWithoutTryingToLoad() {
    assertEquals(Layers(photo = true, remote = false), layersFor(safeImageUrl("http://example.com/a.jpg"), hasPhoto = true, state = LoadState.Loading))
    assertEquals(Layers(photo = false, remote = false), layersFor(null, hasPhoto = false, state = LoadState.Loading))
  }

  @Test
  fun aPieceHasAPictureWithAValidLinkOrANamedPhoto() {
    assertTrue(hasPicture("https://example.com/a.jpg", null))
    assertTrue(hasPicture(null, "glove1"))
    assertTrue(hasPicture("http://example.com/a.jpg", "glove1"))
    assertFalse(hasPicture("http://example.com/a.jpg", null))
    assertFalse(hasPicture(null, null))
  }

  @Test
  fun aFindCountsAsAPictureToLookUp() {
    assertTrue(hasPicture(null, null, "Alfama Lisbon"))
    assertFalse(hasPicture(null, null, "  "))
    assertFalse(hasPicture(null, null, null))
    assertTrue(hasPicture("not a link", "bundled", null))
  }
}
