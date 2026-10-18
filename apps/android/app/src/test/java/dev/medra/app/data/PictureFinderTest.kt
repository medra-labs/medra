package dev.medra.app.data

import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureFinderTest {
  private val found = Lookup.Found("https://cdn.example/a.jpg", "https://t.example/a.jpg", "https://shop.example/a")

  private class Calls(val answer: (String) -> Lookup) {
    val asked = mutableListOf<Pair<String, String?>>()
    suspend fun lookup(q: String, ratio: String?): Lookup { asked += q to ratio; return answer(q) }
  }

  @Test
  fun aFindIsAskedOnceAndThenKnown() = runTest {
    val calls = Calls { found }
    val finder = PictureFinder(calls::lookup)
    assertNull(finder.cached("Alfama Lisbon"))
    assertEquals(found, finder.find("Alfama Lisbon"))
    assertEquals(found, finder.find("  alfama   lisbon "))
    assertEquals(found, finder.cached("Alfama Lisbon"))
    assertEquals(1, calls.asked.size)
  }

  @Test
  fun aMissIsRememberedButAFailureIsNot() = runTest {
    val calls = Calls { if (it == "nothing") Lookup.Missing else Lookup.Failed }
    val finder = PictureFinder(calls::lookup)
    finder.find("nothing"); finder.find("nothing")
    finder.find("broken"); finder.find("broken")
    assertEquals(listOf("nothing", "broken", "broken"), calls.asked.map { it.first })
  }

  @Test
  fun aLookupThatThrowsIsAFailureNotACrash() = runTest {
    val finder = PictureFinder { _, _ -> throw IOException("down") }
    assertEquals(Lookup.Failed, finder.find("Alfama Lisbon"))
  }

  @Test
  fun aBlankOrTinyFindAsksNothing() = runTest {
    val calls = Calls { found }
    val finder = PictureFinder(calls::lookup)
    assertEquals(Lookup.Missing, finder.find(null))
    assertEquals(Lookup.Missing, finder.find("  "))
    assertEquals(Lookup.Missing, finder.find("a"))
    assertTrue(calls.asked.isEmpty())
  }

  @Test
  fun aLongFindIsCutBeforeItIsSent() = runTest {
    val calls = Calls { found }
    PictureFinder(calls::lookup).find("x".repeat(500))
    assertEquals(PictureFinder.MAX_QUERY, calls.asked.single().first.length)
  }

  @Test
  fun theShapeOfTheSlotIsPartOfWhatIsAsked() = runTest {
    val calls = Calls { found }
    val finder = PictureFinder(calls::lookup)
    finder.find("tower", "wide"); finder.find("tower", "square"); finder.find("tower", "wide")
    assertEquals(listOf("tower" to "wide", "tower" to "square"), calls.asked)
  }

  @Test
  fun theBackendAnswerIsReadByItsStatus() {
    val body = """{"image_url":"https://cdn.example/a.jpg","thumbnail_url":"https://t.example/a.jpg","source_url":"https://shop.example/a"}"""
    assertEquals(found, PictureLookupClient.parse(200, body))
    assertEquals(Lookup.Missing, PictureLookupClient.parse(404, ""))
    assertEquals(Lookup.Failed, PictureLookupClient.parse(429, ""))
    assertEquals(Lookup.Failed, PictureLookupClient.parse(502, ""))
    assertEquals(Lookup.Failed, PictureLookupClient.parse(200, "not json"))
    assertEquals(Lookup.Failed, PictureLookupClient.parse(200, "{}"))
  }
}
