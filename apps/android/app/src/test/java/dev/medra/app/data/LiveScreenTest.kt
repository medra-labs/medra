package dev.medra.app.data

import dev.medra.app.contract.Field
import dev.medra.app.contract.Piece
import dev.openui.lang.Library
import dev.openui.lang.Session
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A screen with `$variables` changes in place when the person taps, and keeps their values when it is read again. */
class LiveScreenTest {
  private val library = Library.parse(File("../../../packages/library/generated/library.json").readText())
  private val sample = { name: String -> File("../../../packages/library/samples/$name.openui").readText() }

  private fun open(text: String, previous: Session? = null, said: MutableList<String> = ArrayList()) =
    OpenUiSessions.open(library, previous) { said += it }.also { it.push(text); it.end() }

  private fun group(screen: OpenUiScreen) = screen.piece as Piece.Group

  @Test
  fun aTapOnACarouselMovesTheDetailBelowItWithoutAnyMessage() {
    val said = ArrayList<String>()
    val screen = OpenUiMapper.screen(open(sample("gloves"), said = said))
    val before = group(screen)
    val carousel = before.children[0] as Piece.Carousel
    val detail = before.children[1] as Piece.Detail
    assertEquals(0, carousel.selected)
    assertEquals(0, detail.selected)
    assertEquals(3, detail.children.size)
    assertNotNull(carousel.id)
    assertTrue(screen.live!!.write(carousel.id!!, "selected", 2.0))
    val after = group(screen)
    assertEquals(2, (after.children[0] as Piece.Carousel).selected)
    assertEquals(2, (after.children[1] as Piece.Detail).selected)
    // The pieces that do not read the variable are the same objects, so they are not drawn again.
    assertEquals(before.children[2], after.children[2])
    assertEquals(emptyList<String>(), said)
  }

  @Test
  fun theScreenSaysBeforeATapWhatEachPieceIsWiredTo() {
    val screen = OpenUiMapper.screen(open(sample("gloves")))
    val live = screen.live!!
    val carousel = group(screen).children[0] as Piece.Carousel
    val more = group(screen).children[2] as Piece.Button
    // The carousel keeps its pick on the screen, and the button asks the agent.
    assertTrue(live.binds(carousel.id!!, "selected"))
    assertNull(live.action(carousel.id!!))
    assertEquals(ActionReach.Asks, live.action(more.id!!))
    assertFalse(live.binds(more.id!!, "selected"))
  }

  @Test
  fun theButtonSendsTheNameOfThePickedGloveAsContext() {
    val said = ArrayList<String>()
    val session = open(sample("gloves"), said = said)
    val screen = OpenUiMapper.screen(session)
    screen.live!!.write((group(screen).children[0] as Piece.Carousel).id!!, "selected", 1.0)
    val more = group(screen).children[2] as Piece.Button
    session.click(more.id!!)
    assertEquals(listOf("Enséñame más guantes como este\n\nContext: \"Venum Challenger\""), said)
  }

  @Test
  fun anOptionPickedBeforeThePatchIsStillPickedAfterIt() {
    val first = open(sample("gloves"))
    OpenUiMapper.screen(first).live!!.write("gloves", "selected", 2.0)
    // The next version of the text is read on a new session that was given the old one.
    val again = open(sample("gloves").replace("Acolchado grueso", "Muy acolchado"), previous = first)
    val detail = group(OpenUiMapper.screen(again)).children[1] as Piece.Detail
    assertEquals(2, detail.selected)
  }

  @Test
  fun aChecklistKeepsItsTicksAndTheCountReadsThem() {
    val screen = OpenUiMapper.screen(open(sample("tool")))
    val list = group(screen).children[2] as Piece.Checklist
    assertEquals(emptyList<String>(), list.ticked)
    screen.live!!.write(list.id!!, "ticked", listOf("Pasta", "Albahaca"))
    val after = group(screen)
    assertEquals(listOf("Pasta", "Albahaca"), (after.children[2] as Piece.Checklist).ticked)
    assertEquals("2 de 4 en casa", (after.children[3] as Piece.Progress).label)
    assertEquals(0.5, (after.children[3] as Piece.Progress).value, 0.0)
  }

  @Test
  fun aFormSliderWritesThroughItsFieldAndTheTextFollows() {
    val screen = OpenUiMapper.screen(open(sample("tool")))
    val form = group(screen).children[0] as Piece.Form
    assertEquals(4.0, (form.fields[0] as Field.Slider).value, 0.0)
    assertTrue(screen.live!!.write(form.id!!, "fields/0/value", 9.0))
    assertEquals("Para 9 personas: 900 g de pasta y 1350 g de tomate", (group(screen).children[1] as Piece.Text).text)
  }

  @Test
  fun aVariableOfTheWrongKindDoesNotTakeThePieceAway() {
    val screen = OpenUiMapper.screen(
      open(
        """
        root = Reply([form, tabs, choice, list])
        ${'$'}size = "big"
        ${'$'}tab = "Martes"
        ${'$'}level = null
        ${'$'}got = 5
        form = Form([{kind: "slider", label: "Size", value: ${'$'}size, min: 1, max: 5}])
        tabs = Tabs([{label: "Lunes"}, {label: "Martes"}], ${'$'}tab)
        choice = Choice("Level", ["Easy", "Hard"], ${'$'}level)
        list = Checklist([{text: "a"}], ${'$'}got)
        """.trimIndent(),
      ),
    )
    val pieces = group(screen).children
    assertEquals(4, pieces.size)
    assertEquals(1.0, ((pieces[0] as Piece.Form).fields[0] as Field.Slider).value, 0.0)
    // A name picks the option of that name, and a choice with no value yet starts at the first.
    assertEquals(1, (pieces[1] as Piece.Tabs).selected)
    assertEquals(0, (pieces[2] as Piece.Choice).selected)
    assertNull((pieces[3] as Piece.Checklist).ticked)
  }

  @Test
  fun aPieceWrittenInlineStillGetsAnAddressToWriteTo() {
    val screen = OpenUiMapper.screen(open("root = Reply([Heading(\"x\"), Chips([{label: \"a\"}, {label: \"b\"}], ${'$'}day), Button(\"Go\", @ToAssistant(\"go\"))])"))
    val chips = group(screen).children[1] as Piece.Chips
    assertEquals("~/children/1", chips.id)
    assertEquals("~/children/2", (group(screen).children[2] as Piece.Button).id)
    assertTrue(screen.live!!.write(chips.id!!, "selected", 1.0))
    assertEquals(1, (group(screen).children[1] as Piece.Chips).selected)
  }

  @Test
  fun anUnboundPieceSaysSoSoItCanAskTheAssistantInstead() {
    val screen = OpenUiMapper.screen(open("root = Reply([c])\nc = Chips([{label: \"a\"}, {label: \"b\"}])"))
    assertNull((group(screen).children[0] as Piece.Chips).id)
    assertFalse(screen.live!!.write("c", "selected", 1.0))
  }

  @Test
  fun tappingStaysQuickOnAScreenAsBigAsTheExamples() {
    val screen = OpenUiMapper.screen(open(sample("gloves")))
    val id = (group(screen).children[0] as Piece.Carousel).id!!
    repeat(50) { screen.live!!.write(id, "selected", (it % 3).toDouble()) }
    val start = System.nanoTime()
    repeat(1000) { screen.live!!.write(id, "selected", (it % 3).toDouble()) }
    val perTapMs = (System.nanoTime() - start) / 1e6 / 1000
    println("one tap on the gloves screen reads and maps it in %.3f ms".format(perTapMs))
    assertTrue("a tap took $perTapMs ms", perTapMs < 5.0)
  }

  @Test
  fun aContextIsWrittenAfterTheMessageAsJson() {
    assertEquals("Hi", OpenUiSessions.say("Hi", null))
    assertEquals("Hi\n\nContext: {\"people\":6,\"have\":[\"Pasta\"]}", OpenUiSessions.say("Hi", linkedMapOf("people" to 6.0, "have" to listOf("Pasta"))))
  }
}
