package dev.openui.lang

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What a person's taps do to a screen written with `$variables`: state kept, bindings written back, one notice per change. */
class StateTest {
  private val library = Library.parse(File("../library/generated/library.json").readText())

  private fun session(text: String, runtime: Runtime = Runtime(), onEvent: (HostEvent) -> Unit = {}): Session =
    Session(library, runtime, onEvent = onEvent).also { it.push(text.trimIndent()); it.end() }

  private val gloves = """
    root = Reply([gloves, shown, more])
    ${'$'}pick = 0
    gloves = Carousel([{title: "Everlast"}, {title: "Venum"}, {title: "Saco"}], "list", ${'$'}pick)
    shown = Detail([a, b, c], ${'$'}pick)
    a = Text("first")
    b = Text("second")
    c = Text("third")
    more = Button("More", @ToAssistant("more like this", ${'$'}pick))
  """

  @Test
  fun aBoundPropIsABindingAndTheDetailReadsTheSameVariable() {
    val s = session(gloves)
    val root = assertNotNull(s.render().root)
    val children = root.props["children"] as List<*>
    val carousel = children[0] as Component
    val detail = children[1] as Component
    assertEquals("${'$'}pick", (carousel.props["selected"] as Binding).name)
    assertEquals("${'$'}pick", (detail.props["selected"] as Binding).name)
    assertEquals(0.0, s.state["${'$'}pick"])
  }

  @Test
  fun aHostSetsADeclaredVariableByNameAndNothingElse() {
    val s = session(gloves)
    var notices = 0
    s.onChange = { notices++ }
    assertTrue(s.set("pick", 1.0))
    assertEquals(1.0, s.state["${'$'}pick"])
    assertTrue(s.set("${'$'}pick", 2.0))
    assertEquals(2.0, s.state["${'$'}pick"])
    assertEquals(2, notices)
    assertFalse(s.set("nope", 1.0))
    assertFalse("${'$'}nope" in s.state)
  }

  @Test
  fun writingASelectionChangesTheVariableAndTellsTheHostOnce() {
    val s = session(gloves)
    var notices = 0
    s.onChange = { notices++ }
    assertTrue(s.write("gloves", "selected", 2.0))
    assertEquals(2.0, s.state["${'$'}pick"])
    assertEquals(1, notices)
    // The same value again changes nothing, so nothing is told.
    assertTrue(s.write("gloves", "selected", 2.0))
    assertEquals(1, notices)
  }

  @Test
  fun aPropWithNoVariableIsNotWrittenSoTheHostCanFallBack() {
    val s = session("root = Reply([c])\nc = Chips([{label: \"a\"}, {label: \"b\"}])")
    assertFalse(s.binds("c", "selected"))
    assertFalse(s.write("c", "selected", 1.0))
  }

  @Test
  fun aComponentWrittenInlineIsReachedByItsPath() {
    val s = session("root = Reply([Heading(\"x\"), Chips([{label: \"a\"}, {label: \"b\"}], ${'$'}day)])")
    val address = Address.child(Address.child(Address.ROOT, "children", 1), "x").removeSuffix("/x")
    assertEquals("~/children/1", address)
    assertTrue(s.binds(address, "selected"))
    assertTrue(s.write(address, "selected", 1.0))
    assertEquals(1.0, s.state["${'$'}day"])
  }

  @Test
  fun aFormFieldWrittenWithAVariableKnowsWhereItCameFrom() {
    val s = session(
      """
      root = Reply([form, out])
      ${'$'}oz = 12
      ${'$'}on = false
      form = Form([{kind: "slider", label: "Ounces", value: ${'$'}oz, min: 8, max: 16}, {kind: "switch", label: "Wrist wrap", on: ${'$'}on}])
      out = Text("Weight: " + ${'$'}oz * 28 + " g")
      """,
    )
    val form = (s.render().root!!.props["children"] as List<*>)[0] as Component
    assertEquals("${'$'}oz", form.refs["fields/0/value"])
    assertEquals("${'$'}on", form.refs["fields/1/on"])
    assertEquals(12.0, ((form.props["fields"] as List<*>)[0] as Map<*, *>)["value"])
    assertTrue(s.write("form", "fields/0/value", 14.0))
    assertTrue(s.write("form", "fields/1/on", true))
    val out = (s.render().root!!.props["children"] as List<*>)[1] as Component
    assertEquals("Weight: 392 g", out.props["text"])
  }

  @Test
  fun aFormWhoseFieldsAreNamedByAStatementKeepsItsVariables() {
    val s = session("root = Reply([form])\nfields = [{kind: \"text\", label: \"Name\", value: ${'$'}name}]\nform = Form(fields)")
    val form = (s.render().root!!.props["children"] as List<*>)[0] as Component
    assertEquals("${'$'}name", form.refs["fields/0/value"])
  }

  @Test
  fun ticksStayInTheVariableAndTheButtonSendsThemAsContext() {
    val events = ArrayList<HostEvent>()
    val s = session(
      """
      root = Reply([list, done, send])
      ${'$'}packed = []
      list = Checklist([{text: "Passport"}, {text: "Charger"}, {text: "Mouthguard"}], ${'$'}packed)
      done = Progress("Packed", @Count(${'$'}packed) / 3)
      send = Button("Ask what I forgot", @ToAssistant("What am I missing?", ${'$'}packed))
      """,
      onEvent = { events += it },
    )
    assertTrue(s.write("list", "ticked", listOf("Passport", "Mouthguard")))
    val progress = (s.render().root!!.props["children"] as List<*>)[1] as Component
    assertEquals(2.0 / 3.0, progress.props["value"])
    assertTrue(events.isEmpty(), "ticking tells nobody")
    s.click("send")
    assertEquals(1, events.size)
    assertEquals("What am I missing?", events[0].humanFriendlyMessage)
    assertEquals(listOf("Passport", "Mouthguard"), events[0].params!!["context"])
  }

  @Test
  fun aButtonThatSetsAVariableTellsTheHostOnceForTheWholeAction() {
    val s = session("root = Reply([next])\n${'$'}step = 0\nnext = Button(\"Next\", Action([@Set(${'$'}step, ${'$'}step + 1), @Set(${'$'}last, ${'$'}step)]))")
    var notices = 0
    s.onChange = { notices++ }
    s.click("next")
    assertEquals(1.0, s.state["${'$'}step"])
    assertEquals(1, notices)
  }

  @Test
  fun stateSurvivesTheNextVersionOfTheScreenAndAResetGoesBackToTheDeclaredDefault() {
    val runtime = Runtime()
    val first = session(gloves, runtime)
    first.write("gloves", "selected", 2.0)
    // The model sends a patch and the screen is read again on the same runtime.
    val again = session(gloves.replace("\"first\"", "\"changed\""), runtime)
    assertEquals(2.0, again.state["${'$'}pick"])
    val reset = session(gloves + "\nback = Button(\"Back\", @Reset(${'$'}pick))", runtime)
    assertEquals(2.0, reset.state["${'$'}pick"])
    // Reset needs the button to be on screen.
    val root = session("root = Reply([back])\n${'$'}pick = 0\nback = Button(\"Back\", @Reset(${'$'}pick))", runtime)
    root.write("back", "selected", 1.0)
    root.click("back")
    assertEquals(0.0, root.state["${'$'}pick"])
  }

  @Test
  fun aTernaryAlsoPicksBetweenPiecesAndIndexAnArray() {
    val s = session("root = Reply([${'$'}pick == 0 ? a : b, [a, b][${'$'}pick]])\n${'$'}pick = 1\na = Text(\"one\")\nb = Text(\"two\")")
    val kids = s.render().root!!.props["children"] as List<*>
    assertEquals(listOf("two", "two"), kids.map { (it as Component).props["text"] })
    assertEquals(emptyList(), s.render().errors.map { it.code })
  }

  @Test
  fun aDetailWithNothingSelectedHasNoIndex() {
    val s = session("root = Reply([Detail([a, b], ${'$'}pick)])\na = Text(\"one\")\nb = Text(\"two\")")
    val detail = (s.render().root!!.props["children"] as List<*>)[0] as Component
    assertNotNull(detail.props["selected"] as? Binding)
    assertEquals(null, s.state["${'$'}pick"])
  }
}
