package dev.openui.lang

import java.io.File
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** Behaviour of the core that the conformance fixtures only touch: streaming frames, JavaScript semantics, messages and robustness. */
class CoreTest {
  private val library = Library.parse(File(System.getenv("OPENUI_FIXTURES") ?: "spec/fixtures/1.0", "library.json").readText())

  private fun tree(text: String, final: Boolean = true) = OpenUiParser.parse(text, library).let { p -> p.summary(final = final).tree(p.render(final = final).root).toString() }

  // ── streaming (language.md, section 4) ─────────────────────────────────

  @Test
  fun everyPartialTextIsAValidPage() {
    val chunks = listOf(
      "root = Stack([header, kpis])\\nheader = Head",
      "er(\"Tickets\", \"Today\")\\nkpis = Stack([open",
      ", closed])\\nopen = Metric(\"Open\", @Count(@Filter(tickets.rows, \"status\", \"==\", \"open\")))\\n",
      "closed = Metric(\"Closed\", 8)\\ntickets = Query(\"listTickets\", {}, { rows: [] })\\n",
    ).map { it.replace("\\\\n", "\n") }
    val parser = OpenUiParser(library)
    val frames = ArrayList<String>()
    for (c in chunks) { parser.push(c); val p = parser.program(); frames += p.summary(final = false).tree(p.render(final = false).root).toString() }
    parser.end()
    val p = parser.program()
    val final = p.summary().tree(p.render().root).toString()
    assertTrue(frames.all { it.startsWith("{\"type\":\"Stack\"") }, "an empty Stack at least, from the first chunk: $frames")
    assertEquals(tree(chunks.joinToString("")), final, "at the end of the stream the result equals a batch parse")
  }

  @Test
  fun streamingEqualsParsingAtEverySplitPoint() {
    val root = File(System.getenv("OPENUI_FIXTURES") ?: "spec/fixtures/1.0")
    val inputs = root.walkTopDown().filter { it.name == "input.oui" }.map { it.readText() }.toList()
    assertTrue(inputs.size > 20)
    for (text in inputs) {
      val batch = tree(text)
      for (cut in 0..text.length) {
        val parser = OpenUiParser(library)
        parser.push(text.substring(0, cut))
        parser.program().render(final = false) // every partial text can be read
        parser.push(text.substring(cut))
        parser.end()
        val p = parser.program()
        val streamed = p.summary().tree(p.render().root).toString()
        if (streamed != batch) fail("split at $cut of:\n$text\nbatch:    $batch\nstreamed: $streamed")
      }
    }
  }

  @Test
  fun anOpenBracketAndStringAreClosedForYou() {
    assertEquals("{\"type\":\"Stack\",\"props\":{\"children\":[{\"type\":\"Text\",\"props\":{\"text\":\"hel\"}}]}}", tree("root = Stack([Text(\"hel", final = false))
    assertTrue(OpenUiParser.parse("root = Stack([Text(\"hel", library).incomplete)
  }

  @Test
  fun aClosingBracketThatDoesNotMatchIsIgnoredWhenClosingAndReadAsNull() {
    // The text is closed ignoring the stray `)`, then the stray token starts no expression, so it reads as a null element.
    assertEquals("{\"type\":\"Stack\",\"props\":{\"children\":[{\"type\":\"Text\",\"props\":{\"text\":\"a\"}},null]}}", tree("root = Stack([Text(\"a\")) ])"))
  }

  @Test
  fun aPendingStatementDoesNotReplaceACompletedOneUntilTheEnd() {
    val parser = OpenUiParser(library)
    parser.push("root = Stack([t])\nt = Text(\"done\")\nt = Text(\"new")
    val mid = parser.program()
    assertTrue(mid.summary(final = false).tree(mid.render(final = false).root).toString().contains("done"))
    parser.end()
    val end = parser.program()
    assertTrue(end.summary().tree(end.render().root).toString().contains("new"))
  }

  // ── JavaScript semantics (language.md, section 3.1) ────────────────────

  @Test
  fun numbersPrintTheWayEcmaScriptDoes() {
    val cases = mapOf(1.0 to "1", -0.5 to "-0.5", 0.1 + 0.2 to "0.30000000000000004", 1e21 to "1e+21", 1e-7 to "1e-7", 123456789012345680000.0 to "123456789012345680000", 0.000001 to "0.000001", 1.5e300 to "1.5e+300", 100.0 to "100")
    for ((d, s) in cases) assertEquals(s, Js.numberToString(d), "$d")
  }

  @Test
  fun looseEqualityFollowsIsLooselyEqual() {
    assertTrue(Js.looseEquals(5.0, "5"))
    assertTrue(Js.looseEquals(true, 1.0))
    assertTrue(Js.looseEquals(null, null))
    assertTrue(!Js.looseEquals(null, 0.0))
    assertTrue(!Js.looseEquals(null, ""))
    assertTrue(Js.looseEquals("", 0.0))
    assertTrue(!Js.looseEquals("abc", 0.0))
    assertTrue(Js.looseEquals(listOf(1.0, 2.0), "1,2"))
  }

  @Test
  fun stringsBecomeNumbersAsEcmaScriptReadsThem() {
    assertEquals(0.0, Js.toNumber("abc"))
    assertEquals(0.0, Js.toNumber(""))
    assertEquals(255.0, Js.toNumber("0xff"))
    assertEquals(12.5, Js.toNumber("  12.5 "))
    assertEquals(1.0, Js.toNumber(true))
  }

  // ── messages (prompt.md, section 7) ────────────────────────────────────

  @Test
  fun theLastContentSectionWins() {
    val m = "]]>openui:content?library=x%401\nroot = A\n]]>openui:context\n{}\n]]>openui:content\nroot = B\n]]>openui:end"
    assertEquals("root = B", Messages.content(m))
  }

  @Test
  fun textBeforeTheFirstMarkerIsTheContentWhenThereIsNoContentMarker() {
    assertEquals("root = A", Messages.content("root = A\n]]>openui:end"))
    assertEquals("plain", Messages.content("plain"))
  }

  @Test
  fun aContentMarkerInTheMiddleOfALineStartsANewLine() {
    assertEquals("root = B", Messages.content("root = A]]>openui:content\nroot = B"))
  }

  // ── robustness (language.md, section 10) ───────────────────────────────

  @Test
  fun nothingTheModelWritesCrashesTheHost() {
    val alphabet = listOf("root", " = ", "Stack", "Text", "(", ")", "[", "]", "{", "}", ",", ":", "?", "\"", "'", "\n", "\\", "\$x", "@Count", "@Each", "@Run", "1", "-", "e", ".", "null", "true", "!", "&&", "||", "Query", "Mutation", "Action", "```", "#", "//", "a", "b")
    val rnd = Random(7)
    repeat(3000) {
      val text = (0 until rnd.nextInt(1, 40)).joinToString("") { alphabet[rnd.nextInt(alphabet.size)] }
      val p = OpenUiParser.parse(text, library)
      p.render(Runtime(), final = true).root?.let { Serializer.serialize(it, library) }
      p.render(Runtime(), final = false)
    }
  }

  @Test
  fun deepNestingIsSkippedNotACrash() {
    val text = "root = " + "[".repeat(5000)
    val p = OpenUiParser.parse(text, library)
    assertNull(p.render().root)
    assertNotNull(p.render().errors.firstOrNull { it.code == "parse-failed" || it.code == "no-root" })
  }

  @Test
  fun textWithNoStatementIsParseFailed() {
    val r = OpenUiParser.parse("this is just a sentence", library).render()
    assertEquals(listOf("parse-failed"), r.errors.map { it.code })
  }

  @Test
  fun aSelfReferenceIsACycleNotALoop() {
    val r = OpenUiParser.parse("root = Stack([a])\na = Card(\"t\", [a])", library).render()
    assertTrue("a" in r.unresolved)
    assertNotNull(r.root)
  }

  @Test
  fun aTextTheCoreWritesBackReadsTheSame() {
    val text = "root = Stack([Card(\"A \\\"quoted\\\" title\", [Text(\"x\"), Tag(\"y\", \"red\")]), Metric(\"m\", 1.5)])"
    val p = OpenUiParser.parse(text, library)
    val r = p.render()
    val back = OpenUiParser.parse(Serializer.serialize(r.root!!, library), library)
    assertEquals(p.summary().tree(r.root).toString(), back.summary().tree(back.render().root).toString())
    assertEquals(JsonPrimitive("A \"quoted\" title"), (p.summary().value(((r.root!!.props["children"] as List<*>)[0] as Component).props["title"])))
  }
}
