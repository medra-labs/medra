package dev.medra.app.ui.chat

import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.ChatFile
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Files in a conversation, as the server logs them (services/src/medra/attachments/api.py): an `attachment` event with
 * the file's name, kind and size before the message it goes with, and `attachment_removed` when one is taken out.
 */
class ChatFilesTest {
  private fun line(type: String, text: String, seq: Int = 1) = "data: " + buildJsonObject { put("seq", seq); put("type", type); put("text", text) }

  private val report = buildJsonObject {
    put("id", "a1b2c3"); put("name", "Informe año.pdf"); put("type", "pdf"); put("media", "application/pdf"); put("size", 182_000)
    put("unit", "page"); put("units", 12); put("readable", true); put("note", null as String?)
  }.toString()

  private val scan = buildJsonObject {
    put("id", "d4e5f6"); put("name", "Escaneo.pdf"); put("type", "pdf"); put("size", 90_000); put("readable", false)
    put("note", "Escaneo.pdf parece un escaneo: no tiene texto que leer.")
  }.toString()

  @Test
  fun anAttachmentAndItsRemovalAreRead() {
    val read = AssistantClient.event(line("attachment", report)) as AssistantEvent.Attachment
    assertEquals(ChatFile("a1b2c3", "Informe año.pdf", "pdf", 182_000, readable = true, note = null), read.file)
    val unreadable = AssistantClient.event(line("attachment", scan)) as AssistantEvent.Attachment
    assertEquals(false, unreadable.file.readable)
    assertEquals("Escaneo.pdf parece un escaneo: no tiene texto que leer.", unreadable.file.note)
    assertEquals(AssistantEvent.AttachmentRemoved("a1b2c3"), AssistantClient.event(line("attachment_removed", """{"id": "a1b2c3"}""")))
  }

  @Test
  fun anEventThePhoneCannotReadIsLeftOutInsteadOfBreakingTheChat() {
    // A kind it does not know, a file with no id, text that is not JSON, and a question without its id.
    assertNull(AssistantClient.event(line("something_new", """{"x": 1}""")))
    assertNull(AssistantClient.event(line("attachment", """{"name": "x.pdf"}""")))
    assertNull(AssistantClient.event(line("attachment", "not json")))
    assertNull(AssistantClient.event(line("attachment_removed", "{}")))
    assertNull(AssistantClient.event(line("ask", """{"title": "no id"}""")))
    assertNull(AssistantClient.event("data: not json at all"))
  }

  @Test
  fun aFileGoesWithTheMessageAfterItAndShowsOnce() {
    val pdf = AssistantClient.event(line("attachment", report)) as AssistantEvent.Attachment
    var log = ChatLog()
    // A first exchange, then a file, then the message it goes with.
    log = log.after(1, AssistantEvent.Message("hola")).after(2, AssistantEvent.Done("hola"))
    log = log.after(3, pdf)
    assertEquals(listOf(1), log.files.map { it.at })
    assertEquals(listOf(pdf.file.id), filesWaiting(log.files, log.turns.size).map { it.id })
    log = log.after(4, AssistantEvent.Message("resúmelo"))
    assertEquals(listOf(pdf.file.id), filesAt(log.files, 1).map { it.id })
    assertTrue(filesWaiting(log.files, log.turns.size).isEmpty())
    // The log telling it again (a phone that added it from its upload) changes nothing.
    log = log.after(5, pdf)
    assertEquals(1, log.files.size)
    // Taken out later: it stays where it was, struck through.
    log = log.after(6, AssistantEvent.AttachmentRemoved(pdf.file.id))
    assertTrue(log.files.single().removed)
    // One taken out before its message went is gone, not struck through.
    log = log.after(7, AssistantEvent.Attachment(pdf.file.copy(id = "late"))).after(8, AssistantEvent.AttachmentRemoved("late"))
    assertEquals(listOf(pdf.file.id), log.files.map { it.id })
    // An event already seen changes nothing.
    assertEquals(log, log.after(8, AssistantEvent.AttachmentRemoved("other")))
  }

  @Test
  fun aFileWaitingForUndoLeavesTheBarButStaysStruckThroughInTheThread() {
    val sent = ChatFile("a", "a.pdf", "pdf", 1, at = 0)
    val waiting = ChatFile("b", "b.csv", "csv", 1, at = 1)
    assertEquals(listOf(sent.copy(removed = true)), filesShown(listOf(sent, waiting), hidden = setOf("a", "b"), turns = 1))
    assertEquals(listOf(sent, waiting), filesShown(listOf(sent, waiting), emptySet(), 1))
  }

  @Test
  fun aFilesKindComesFromItsNameOrItsMediaType() {
    val cases = listOf(
      ("Informe.PDF" to null) to "pdf",
      ("datos.csv" to "text/csv") to "csv",
      ("notas" to "text/markdown") to "md",
      ("x" to "text/plain") to "txt",
      ("x" to "application/pdf") to "pdf",
    )
    for ((input, kind) in cases) assertEquals(input.toString(), kind, fileKind(input.first, input.second))
  }
}
