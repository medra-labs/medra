package dev.medra.app.ui.memory

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.DeleteResult
import dev.medra.app.data.LineChange
import dev.medra.app.data.MemoryClient
import dev.medra.app.data.MemoryGroup
import dev.medra.app.data.MemoryListing
import dev.medra.app.data.MemoryNote
import dev.medra.app.data.NoteResult
import dev.medra.app.data.NoteRow
import dev.medra.app.data.RenameResult
import dev.medra.app.data.Reply
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private val compra = MemoryNote(name = "Compra", group = "other", firstLine = "Compra", lines = listOf("- Leche", "- Pan"))

/** A note renamed and deleted from its page (`POST /memory/notes/{name}/rename`, `DELETE /memory/notes/{name}`). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
class NoteRenameTest {
  @get:Rule val rule = createComposeRule()

  @Test
  fun everyAnswerToARenameAndADeleteReadsAsWhatItMeans() {
    val note = """{"name":"Lista de la compra","group":"other","first_line":"Leche","lines":["- Leche"],"log":[]}"""
    val renames = listOf(
      Reply(200, note) to RenameResult.Renamed(MemoryClient.parseNote(note)),
      Reply(409, """{"detail":"there is already a note by that name"}""") to RenameResult.Taken,
      Reply(409, """{"detail":"an app keeps its data in that note; change it from the app"}""") to RenameResult.AppKeeps,
      Reply(400, """{"detail":"that is not a valid note name"}""") to RenameResult.Refused("that is not a valid note name"),
      null to RenameResult.Unreachable,
    )
    for ((reply, result) in renames) assertEquals("$reply", result, MemoryClient.renamed(reply))
    val deletes = listOf(
      Reply(200, """{"deleted":"Compra","still_there":false}""") to DeleteResult.Deleted,
      Reply(200, """{"deleted":"Compra","still_there":true}""") to DeleteResult.Refused("still there"),
      Reply(409, """{"detail":"an app keeps its data in that note"}""") to DeleteResult.AppKeeps,
      null to DeleteResult.Unreachable,
    )
    for ((reply, result) in deletes) assertEquals("$reply", result, MemoryClient.deleted(reply))
  }

  @Test
  fun aNoteWhoseDeleteWaitsForItsUndoLeavesTheList() {
    val listing = MemoryListing(listOf(MemoryGroup("other", "Otras", notes = listOf(NoteRow("Compra", "other"), NoteRow("Viajes", "other")))))
    assertEquals(listOf("Viajes"), listing.without(setOf("Compra")).groups.single().notes.map { it.name })
    assertEquals(listing, listing.without(emptySet()))
  }

  @Test
  fun aTakenNameIsSaidInPlaceAndTheEditorStaysOpen() {
    val sent = ArrayList<String>()
    val state = NoteState(compra, loading = false)
    rule.setContent {
      MaterialTheme {
        NotePage(state, null, MemorySettings(), onBack = {}, onToggle = {}, onEdit = { _, _ -> true }, onDelete = { true }, onAdd = { true }, onRename = { sent += it; false })
      }
    }
    rule.onNodeWithTag("note-menu").performClick()
    rule.onNodeWithTag("note-rename").performClick()
    rule.onNodeWithTag("note-name-field").performTextClearance()
    rule.onNodeWithTag("note-name-field").performTextInput("Viajes")
    rule.onNodeWithTag("note-name-save").performClick()
    rule.waitForIdle()
    assertEquals(listOf("Viajes"), sent)
    rule.onNodeWithTag("note-name-editor").assertIsDisplayed()
  }

  @Test
  fun theReasonANameWasNotGivenIsInWords() {
    rule.setContent {
      MaterialTheme {
        NotePage(NoteState(compra, loading = false, naming = RenameResult.Taken), null, MemorySettings(), onBack = {}, onToggle = {}, onEdit = { _, _ -> true }, onDelete = { true }, onAdd = { true })
      }
    }
    rule.onNodeWithTag("note-menu").performClick()
    rule.onNodeWithTag("note-rename").performClick()
    rule.onNodeWithText("Ya hay otra nota con ese nombre.").assertIsDisplayed()
  }
}

@OptIn(ExperimentalCoroutinesApi::class)
class NoteRenameModelTest {
  @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @After fun tearDown() = Dispatchers.resetMain()

  private class Fake(val rename: (String) -> RenameResult) : MemoryApi {
    val changed = ArrayList<String>()
    val deleted = ArrayList<String>()
    override suspend fun listing(agent: String?, lang: String?) = null
    override suspend fun note(name: String) = compra
    override suspend fun change(name: String, change: LineChange): NoteResult { changed += name; return NoteResult.Saved(compra) }
    override suspend fun rename(name: String, new: String) = rename(new)
    override suspend fun delete(name: String): DeleteResult { deleted += name; return DeleteResult.Deleted }
  }

  @Test
  fun aRenamedNoteIsChangedAndDeletedUnderItsNewName() = runTest {
    val fake = Fake { RenameResult.Renamed(compra.copy(name = it)) }
    val model = NoteViewModel("Compra", null, fake)
    advanceUntilIdle()
    val done = model.rename(" Lista de la compra ")
    advanceUntilIdle()
    assertTrue(done.await())
    assertEquals("Lista de la compra", model.name)
    assertEquals("Lista de la compra", model.state.value.note?.name)
    model.add("- Huevos").also { advanceUntilIdle() }
    assertEquals(listOf("Lista de la compra"), fake.changed)
    assertTrue(model.delete())
    assertEquals(listOf("Lista de la compra"), fake.deleted)
  }

  @Test
  fun aNameThatWasNotGivenLeavesTheNoteAsItWas() = runTest {
    val model = NoteViewModel("Compra", null, Fake { RenameResult.AppKeeps })
    advanceUntilIdle()
    val done = model.rename("Agua")
    advanceUntilIdle()
    assertFalse(done.await())
    assertEquals("Compra", model.name)
    assertEquals(RenameResult.AppKeeps, model.state.value.naming)
    model.clearNaming()
    assertEquals(null, model.state.value.naming)
  }
}
