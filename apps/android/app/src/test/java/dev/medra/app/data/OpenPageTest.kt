package dev.medra.app.data

import dev.medra.app.contract.Piece
import dev.medra.app.ui.chat.ChatLog
import dev.medra.app.ui.chat.ChatTurn
import dev.medra.app.ui.chat.OpenedPage
import dev.medra.app.ui.chat.after
import dev.openui.lang.Library
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A tap on something that carries `@Open` asks for a page (docs/DECISIONS.md, "Tapping opens a page"), and not the agent. */
class OpenPageTest {
  private val library = Library.parse(File("../../../packages/library/generated/library.json").readText())

  private val lisbon =
    """
    root = Reply([places, belem, more])
    places = Carousel([{title: "Alfama", find: "Alfama Lisbon", action: @Open("Alfama", "Una ruta por Alfama", {city: "Lisboa"})}, {title: "Belém", find: "Belém Lisbon"}], "poster")
    belem = Row("Torre de Belém", @Open("Torre de Belém", "Cómo visitarla"))
    more = Button("Otra ciudad", @ToAssistant("Enséñame otra ciudad"))
    """.trimIndent()

  @Test
  fun aCardOrARowThatCarriesOpenAsksForAPageWithItsTitleWhatAndContextAndSaysNothingToTheAgent() {
    val said = ArrayList<String>()
    val pages = ArrayList<PageAsk>()
    val session = OpenUiSessions.open(library, null, page = { pages += it }) { said += it }.also { it.push(lisbon); it.end() }
    val screen = OpenUiMapper.screen(session)
    val group = screen.piece as Piece.Group
    val carousel = group.children[0] as Piece.Carousel
    val row = group.children[1] as Piece.Row
    val live = screen.live!!
    // Read before the tap: the first card and the row open a page; the second card has no action of its own.
    assertEquals(ActionReach.Page, live.action(itemKey(carousel.id!!, "items", 0)))
    assertNull(live.action(itemKey(carousel.id!!, "items", 1)))
    assertEquals(ActionReach.Page, live.action(row.id!!))
    assertEquals(ActionReach.Asks, live.action((group.children[2] as Piece.Button).id!!))
    OpenUiSessions.click(session, itemKey(carousel.id!!, "items", 0))
    OpenUiSessions.click(session, row.id!!)
    assertEquals(listOf(PageAsk("Alfama", "Una ruta por Alfama", JsonObject(mapOf("city" to JsonPrimitive("Lisboa")))), PageAsk("Torre de Belém", "Cómo visitarla")), pages)
    assertTrue(said.isEmpty())
  }

  @Test
  fun thePageStreamIsReadEventByEvent() {
    assertEquals(PageEvent.Opened("pabc", "Alfama", true), PagesClient.event("""data: {"type": "page", "text": "{\"id\": \"pabc\", \"title\": \"Alfama\", \"cached\": true}"}"""))
    assertEquals(PageEvent.Delta("root"), PagesClient.event("""data: {"type": "delta", "text": "root"}"""))
    assertEquals(PageEvent.Retry(), PagesClient.event("""data: {"type": "retry", "text": ""}"""))
    assertEquals(PageEvent.Retry(RetryCause.Faults), PagesClient.event("""data: {"type": "retry", "text": "{\"cause\": \"faults\", \"faults\": []}"}"""))
    assertEquals(PageEvent.Done("x"), PagesClient.event("""data: {"type": "done", "text": "x"}"""))
    assertEquals(PageEvent.Failed("no"), PagesClient.event("""data: {"type": "error", "text": "no"}"""))
    assertNull(PagesClient.event("""data: {"type": "ping", "text": ""}"""))
    assertNull(PagesClient.event(""))
  }

  @Test
  fun aPageOpenedFromAnAnswerIsAQuietLineUnderThatAnswerOnce() {
    val opened = AssistantClient.event("""data: {"type": "opened", "text": "{\"turn\": 0, \"page\": \"pabc\", \"title\": \"Alfama\"}"}""")
    assertEquals(AssistantEvent.Opened(0, "pabc", "Alfama"), opened)
    val log = ChatLog(listOf(ChatTurn("qué ver en Lisboa", working = false, opened = listOf(OpenedPage("Alfama", what = "Una ruta"))), ChatTurn("y Oporto", working = false)), 4)
    val after = log.after(5, opened!!)
    // The line opened on this phone takes the server's id, and stays one line; the other turn is left as it was.
    assertEquals(listOf(OpenedPage("Alfama", "pabc", "Una ruta")), after.turns[0].opened)
    assertEquals(emptyList<OpenedPage>(), after.turns[1].opened)
    assertEquals(after.turns, after.after(6, AssistantEvent.Opened(0, "pabc", "Alfama")).turns)
  }
}
