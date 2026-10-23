package dev.medra.app.data

import dev.medra.app.contract.Piece
import dev.openui.lang.Library
import dev.openui.lang.Session
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A page written piece by piece (docs/DECISIONS.md, "A page streams in piece by piece"): read again at every chunk as the
 * phone does, each piece shows as soon as its statement is written, none that showed goes away while the rest is written,
 * and the status line can count how far the screen is.
 */
class StreamSteadyTest {
  private val library = Library.parse(File("../../../packages/library/generated/library.json").readText())

  private val page =
    """
    Una ruta corta por el barrio más antiguo.

    ```openui-lang
    root = Reply([intro, stops, tip, more])
    intro = Metric("Duración", "2 h", [1, 2], "h", "A pie", 2, ["a", "b"], [1, 2], 0, 3)
    stops = Carousel([{title: "Sé", find: "Lisbon Cathedral"}, {title: "Miradouro", find: "Miradouro Santa Luzia"}], "poster")
    tip = Row("Mejor al atardecer")
    more = Button("Otra ruta", @ToAssistant("Otra ruta"))
    ```
    """.trimIndent()

  private fun read(text: String, before: Session?, final: Boolean): Pair<Session?, OpenUiScreen> {
    val code = ReplySplit.of(text).code ?: return before to OpenUiScreen(null, emptyList())
    val s = OpenUiSessions.open(library, before) {}
    s.push(code)
    if (final) s.end()
    return s to OpenUiMapper.screen(s)
  }

  private fun count(screen: OpenUiScreen): Int = when (val p = screen.piece) {
    is Piece.Group -> p.children.size
    null -> 0
    else -> 1
  }

  @Test
  fun eachPieceShowsAsItsStatementIsWrittenAndNoneGoesAway() {
    var session: Session? = null
    var shown: OpenUiScreen? = null
    var text = ""
    val counts = ArrayList<Int>()
    val progress = ArrayList<StreamProgress?>()
    for (chunk in page.chunked(12)) {
      text += chunk
      val (s, screen) = read(text, session, final = false)
      session = s
      shown = steadyScreen(shown, screen, final = false)
      counts += count(shown)
      progress += streamProgress(ReplySplit.of(text).code, shown)
    }
    // The pieces came one after another, and the number on screen never went down.
    assertEquals(listOf(0, 1, 2, 3, 4), counts.distinct())
    assertTrue(counts.zipWithNext().all { (a, b) -> b >= a })
    // The status line knew there would be four as soon as the root was written, and counted up to them.
    assertEquals(4, progress.filterNotNull().first().total)
    assertEquals(listOf(0, 1, 2, 3, 4), progress.filterNotNull().map { it.shown }.distinct())
    // Whole, it is exactly what was written.
    val (_, whole) = read(text, session, final = true)
    assertEquals(4, count(steadyScreen(shown, whole, final = true)))
  }

  @Test
  fun withoutTheSteadyScreenAHalfWrittenVariantWouldHideAPieceForAMoment() {
    // The carousel's variant cut at "pos": the reader leaves the carousel out until "poster" is whole.
    val whole = page.substringBefore("\"poster\")") + "\"poster\")"
    val cut = page.substringBefore("\"poster\")") + "\"pos"
    val (s1, before) = read(whole, null, final = false)
    val (_, during) = read(cut, s1, final = false)
    assertTrue(count(during) < count(before))
    assertEquals(count(before), count(steadyScreen(before, during, final = false)))
    // Whole, the screen is what the reader says, even when that has fewer pieces.
    assertEquals(count(during), count(steadyScreen(before, during, final = true)))
  }

  @Test
  fun aScreenWithNoRootListYetHasNoProgress() {
    assertNull(streamProgress(null, OpenUiScreen(null, emptyList())))
    assertNull(streamProgress("root = Reply([", OpenUiScreen(null, emptyList())))
    assertEquals(StreamProgress(0, 2), streamProgress("root = Reply([a, b])\na = Row(\"x", OpenUiScreen(null, emptyList())))
  }
}
