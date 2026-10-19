package dev.medra.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Medra knows about the person, read as services/src/medra/memory/api.py writes it, and each change as it sends it. */
class MemoryClientTest {
  private val note = """
    {"name": "study", "group": "other", "first_line": "Study", "count": 4,
     "changed": {"at": "2026-10-19T08:31:00+02:00", "by": "person", "agent": null},
     "used_by": [{"id": "planner", "name": "Planner", "icon": "calendar", "at": "2026-10-19T08:30:00+02:00"}],
     "lines": ["# Study", "- Studies in the morning, before 10:00", "- Likes 45 minute blocks"],
     "log": [{"at": "2026-10-19T08:31:00+02:00", "by": "person", "op": "edit", "line": 1, "text": "- Studies in the morning, before 10:00", "was": "- Studies in the evening, after 19:00", "agent": null},
             {"at": "2026-10-18T21:00:00+02:00", "by": "agent", "op": "add", "line": 3, "text": "- No reminders on weekends", "was": null, "agent": {"id": "study", "name": "Study", "icon": "graduation-cap"}}]}
  """.trimIndent()

  @Test
  fun aListingKeepsTheGroupsInTheServersOrderAndWhoChangedEachNote() {
    val text = """{"groups": [{"id": "about", "title": "Sobre ti", "icon": "user", "notes": []},
      {"id": "other", "title": "Otras notas", "icon": "notebook-text", "notes": [$note]}], "agent": null}"""
    val listing = MemoryClient.parseListing(text)
    assertEquals(listOf("about", "other"), listing.groups.map { it.id })
    val row = listing.groups[1].notes.single()
    assertEquals("Study", row.firstLine)
    assertEquals("person", row.changed?.by)
    assertEquals(listOf("Planner"), row.usedBy.map { it.name })
    assertTrue(MemoryClient.parseListing("""{"groups": [{"id": "about", "title": "About you"}]}""").empty)
  }

  @Test
  fun aNoteHasItsLinesAndItsLogNewestFirst() {
    val read = MemoryClient.parseNote(note)
    assertEquals("- Studies in the morning, before 10:00", read.lines[1])
    assertEquals(listOf("person", "agent"), read.log.map { it.by })
    assertEquals("Study", read.log[1].agent?.name)
    assertEquals("- Studies in the evening, after 19:00", read.log[0].was)
  }

  @Test
  fun eachChangeIsSentWithTheLineAsItWasShown() {
    fun body(change: LineChange) = Json.parseToJsonElement(change.body()).jsonObject.mapValues { it.value.jsonPrimitive.content }
    assertEquals(mapOf("op" to "edit", "at" to "1", "text" to "- a", "was" to "- b"), body(LineChange.Edit(1, "- a", "- b")))
    assertEquals(mapOf("op" to "delete", "at" to "2", "was" to "- b"), body(LineChange.Delete(2, "- b")))
    assertEquals(mapOf("op" to "add", "text" to "- c"), body(LineChange.Add("- c")))
  }

  @Test
  fun aNoteThatChangedMeanwhileComesBackAsItIsNow() {
    val conflict = MemoryClient.result(Reply(409, """{"detail": {"message": "that line changed since it was opened", "note": $note}}"""))
    assertTrue(conflict is NoteResult.Conflict)
    assertEquals(3, (conflict as NoteResult.Conflict).note.lines.size)
    assertEquals(NoteResult.Refused("a line needs some text"), MemoryClient.result(Reply(400, """{"detail": "a line needs some text"}""")))
    assertEquals(NoteResult.Refused("that line is not in the note any more"), MemoryClient.result(Reply(409, """{"detail": "that line is not in the note any more"}""")))
    assertTrue(MemoryClient.result(Reply(200, note)) is NoteResult.Saved)
    assertEquals(NoteResult.Unreachable, MemoryClient.result(null))
  }

  @Test
  fun aNamesSpacesAndAccentsAreKeptInThePath() {
    assertEquals("/memory/notes/App%20-%20Caf%C3%A9", MemoryClient.path("App - Café"))
  }
}
