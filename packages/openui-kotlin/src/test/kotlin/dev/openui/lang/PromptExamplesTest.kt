package dev.openui.lang

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The worked examples in the generated prompt are programs the reader accepts, and the interactive ones work when tapped. */
class PromptExamplesTest {
  private val library = Library.parse(File("../library/generated/library.json").readText())
  private val prompt = File("../library/generated/prompt.txt").readText()

  /** The openui-lang fences inside the `<example>` blocks that hold a whole screen (one with a root). */
  private val screens: List<String> =
    Regex("<example>(.*?)</example>", RegexOption.DOT_MATCHES_ALL).findAll(prompt)
      .flatMap { Regex("```openui-lang\n(.*?)```", RegexOption.DOT_MATCHES_ALL).findAll(it.groupValues[1]).map { f -> f.groupValues[1].trim() } }
      .filter { it.lines().any { l -> l.startsWith("root = ") } }
      .toList()

  private fun open(text: String, events: MutableList<HostEvent> = ArrayList()) =
    Session(library, onEvent = { events += it }).also { it.push(text); it.end() }

  private fun children(s: Session) = s.render().root!!.props["children"] as List<*>

  @Test
  fun everyExampleScreenReadsWithoutErrors() {
    assertTrue(screens.size >= 4, "found ${screens.size} screens")
    for (text in screens) assertEquals(emptyList(), open(text).render().errors.map { it.code }, text)
  }

  @Test
  fun theGlovesExampleSwapsItsDetailWhenAGloveIsTappedAndSendsTheNameOfTheOneThatIsPicked() {
    val text = screens.single { "Detail(" in it }
    val events = ArrayList<HostEvent>()
    val s = open(text, events)
    fun detail() = children(s)[1] as Component
    fun shownTitle(): Any? = (((detail().props["children"] as List<*>)[(s.state["\$pick"] as Double).toInt()]) as Component).let { g -> ((g.props["children"] as List<*>)[0] as Component).props["title"] }
    assertEquals("Everlast Elite 2, 12 oz", shownTitle())
    assertTrue(s.write("gloves", "selected", 1.0))
    assertEquals("Venum Challenger, 14 oz", shownTitle())
    s.click("more")
    assertEquals("Enséñame más guantes como este", events.single().humanFriendlyMessage)
    assertEquals("Venum Challenger", events.single().params!!["context"])
    // Three details, three rows each, a photo first; only the gloves with a known price have one.
    for (group in detail().props["children"] as List<*>) {
      val parts = (group as Component).props["children"] as List<*>
      assertEquals(listOf("Photo", "Row", "Row", "Row"), parts.map { (it as Component).type })
    }
    val subs = (detail().props["children"] as List<*>).map { (((it as Component).props["children"] as List<*>)[0] as Component).props["sub"] }
    assertEquals(listOf("49 €", null, "19 €"), subs)
  }

  @Test
  fun theToolExampleComputesFromTheSliderAndTheTicksAndSendsBoth() {
    val text = screens.single { "Checklist(" in it && "Form(" in it }
    val events = ArrayList<HostEvent>()
    val s = open(text, events)
    assertEquals("Para 4 personas: 400 g de pasta y 600 g de tomate", (children(s)[1] as Component).props["text"])
    assertTrue(s.write("people", "fields/0/value", 6.0))
    assertEquals("Para 6 personas: 600 g de pasta y 900 g de tomate", (children(s)[1] as Component).props["text"])
    assertTrue(s.write("list", "ticked", listOf("Pasta", "Parmesano")))
    val count = children(s)[3] as Component
    assertEquals("2 de 4 en casa", count.props["label"])
    assertEquals(0.5, count.props["value"])
    s.click("ask")
    val sent = events.single()
    assertEquals("Dime qué me falta por comprar", sent.humanFriendlyMessage)
    assertEquals(mapOf("people" to 6.0, "have" to listOf("Pasta", "Parmesano")), sent.params!!["context"])
  }
}
