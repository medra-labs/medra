package dev.medra.app.ui.memory

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.ChatCard
import dev.medra.app.data.LineChange
import dev.medra.app.data.MemoryAgent
import dev.medra.app.data.MemoryGroup
import dev.medra.app.data.MemoryListing
import dev.medra.app.data.MemoryNote
import dev.medra.app.data.NoteChange
import dev.medra.app.data.NoteLogEntry
import dev.medra.app.data.NoteResult
import dev.medra.app.data.NoteRow
import dev.medra.app.data.NoteUser
import dev.medra.app.ui.chat.ChatCardView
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private val study = MemoryNote(
  name = "study",
  group = "other",
  firstLine = "Study",
  changed = NoteChange("2026-10-19T08:31:00+02:00", "agent", MemoryAgent("planner", "Planner")),
  usedBy = listOf(NoteUser("planner", "Planner")),
  lines = listOf("# Study", "- Studies in the evening, after 19:00", "- Likes 45 minute blocks"),
  log = listOf(NoteLogEntry("2026-10-19T08:31:00+02:00", "agent", "add", 2, "- Likes 45 minute blocks", agent = MemoryAgent("planner", "Planner"))),
)

/** The memory screens as a person uses them: the list by group, a note opened, a line changed, deleted and added, and the chat's card. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class MemoryScreenUiTest {
  @get:Rule val rule = createComposeRule()

  private val edits = ArrayList<Pair<Int, String>>()
  private val deleted = ArrayList<Int>()
  private val added = ArrayList<String>()

  private fun page(state: NoteState, focus: Int? = null, onToggle: (Int) -> Unit = {}) {
    rule.setContent {
      MaterialTheme {
        NotePage(state, focus, MemorySettings(), onBack = {}, onToggle = onToggle, onEdit = { i, t -> edits += i to t; true }, onDelete = { deleted += it; true }, onAdd = { added += it; true })
      }
    }
  }

  @Test
  fun `the list shows each group with its notes and who changed them, and opens a note`() {
    val opened = ArrayList<String>()
    val listing = MemoryListing(
      listOf(
        MemoryGroup("about", "About you", "user", emptyList()),
        MemoryGroup("other", "Other notes", "notebook-text", listOf(NoteRow("study", "other", "Study", 3, NoteChange("2026-10-19T08:31:00+02:00", "person")))),
      ),
    )
    rule.setContent { MaterialTheme { MemoryList(MemoryState(listing, loading = false), onBack = {}, onOpen = { opened += it }) } }
    rule.onNodeWithText("What Medra knows about you").assertIsDisplayed()
    rule.onNodeWithText("Other notes").assertIsDisplayed()
    // An empty group is not shown.
    assertTrue(rule.onAllNodes(androidx.compose.ui.test.hasText("About you")).fetchSemanticsNodes().isEmpty())
    rule.onNodeWithText("Changed by you", substring = true).assertIsDisplayed()
    rule.onNodeWithTag("note-study").performClick()
    assertEquals(listOf("study"), opened)
  }

  @Test
  fun `from an agents card the list says whose it is, and says so when it used nothing`() {
    rule.setContent { MaterialTheme { MemoryList(MemoryState(MemoryListing(listOf(MemoryGroup("other", "Other notes")), MemoryAgent("planner", "Planner")), loading = false), onBack = {}, onOpen = {}) } }
    rule.onNodeWithText("What Planner knows").assertIsDisplayed()
    rule.onNodeWithText("Planner has not used any note yet.").assertIsDisplayed()
  }

  @Test
  fun `a note shows its lines as Markdown reads, who uses it and its log`() {
    page(NoteState(study, loading = false))
    rule.onNodeWithText("Study").assertIsDisplayed()
    rule.onNodeWithText("Studies in the evening, after 19:00").assertIsDisplayed()
    rule.onNodeWithText("Used by Planner").assertIsDisplayed()
    rule.onNodeWithText("Line 3 added").assertIsDisplayed()
  }

  @Test
  fun `a line opened in place is saved as the person wrote it`() {
    page(NoteState(study, loading = false, open = 1))
    rule.onNodeWithTag("line-field").performTextClearance()
    rule.onNodeWithTag("line-field").performTextInput("- Studies in the morning, before 10:00")
    rule.onNodeWithTag("line-save").performClick()
    rule.waitForIdle()
    assertEquals(listOf(1 to "- Studies in the morning, before 10:00"), edits)
  }

  @Test
  fun `tapping a line opens it, and a new line is added at the end`() {
    val toggled = ArrayList<Int>()
    page(NoteState(study, loading = false), onToggle = { toggled += it })
    rule.onNodeWithTag("line-2").performClick()
    rule.onNodeWithTag("line-add").performClick()
    assertEquals(listOf(2, NEW_LINE), toggled)
  }

  @Test
  fun `a new line is written in its own tray`() {
    page(NoteState(study, loading = false, open = NEW_LINE))
    rule.onNodeWithTag("line-field").performTextInput("- Exam on 12 January")
    rule.onNodeWithTag("line-save").performClick()
    rule.waitForIdle()
    assertEquals(listOf("- Exam on 12 January"), added)
  }

  @Test
  fun `a note that changed meanwhile says so`() {
    page(NoteState(study, loading = false, problem = NoteProblem.Changed))
    rule.onNodeWithText("The note changed while you were writing", substring = true).assertIsDisplayed()
  }

  @Test
  fun `the remembered card says what the agent kept and opens the note at that line`() {
    val opened = ArrayList<Pair<String, Int?>>()
    rule.setContent {
      MaterialTheme {
        CompositionLocalProvider(LocalOpenNote provides { name, line -> opened += name to line }) {
          ChatCardView(ChatCard.Note("study", "Study", made = false, added = "Exam on 12 January", at = 4))
        }
      }
    }
    rule.onNodeWithText("Remembered · Exam on 12 January").assertIsDisplayed()
    rule.onNodeWithText("study").performClick()
    assertEquals(listOf("study" to 4), opened)
  }
}

/** The note's view model against a fake server: each change is the server's answer, and a conflict shows the note as it is. */
@OptIn(ExperimentalCoroutinesApi::class)
class NoteViewModelTest {
  @org.junit.Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @After fun tearDown() = Dispatchers.resetMain()

  private class Fake(var answer: (LineChange) -> NoteResult) : MemoryApi {
    val sent = ArrayList<LineChange>()
    override suspend fun listing(agent: String?, lang: String?) = null
    override suspend fun note(name: String) = study
    override suspend fun change(name: String, change: LineChange): NoteResult { sent += change; return answer(change) }
  }

  @Test
  fun `an edit is sent with the line as it was shown and the note becomes the servers`() = runTest {
    val after = study.copy(lines = listOf("# Study", "- Studies in the morning", "- Likes 45 minute blocks"))
    val fake = Fake { NoteResult.Saved(after) }
    val model = NoteViewModel("study", 2, fake)
    advanceUntilIdle()
    model.toggle(1)
    val done = model.edit(1, " - Studies in the morning ")
    advanceUntilIdle()
    assertTrue(done.await())
    assertEquals(listOf(LineChange.Edit(1, "- Studies in the morning", "- Studies in the evening, after 19:00")), fake.sent)
    assertEquals(after, model.state.value.note)
    assertEquals(null, model.state.value.open)
    assertEquals(2, model.focus)
  }

  @Test
  fun `clearing a line deletes it, and the same text changes nothing`() = runTest {
    val fake = Fake { NoteResult.Saved(study) }
    val model = NoteViewModel("study", null, fake)
    advanceUntilIdle()
    model.edit(2, "  ").also { advanceUntilIdle() }
    model.edit(1, "- Studies in the evening, after 19:00").also { advanceUntilIdle() }
    assertEquals(listOf(LineChange.Delete(2, "- Likes 45 minute blocks")), fake.sent)
  }

  @Test
  fun `a conflict shows the note as it is now and keeps nothing of the change`() = runTest {
    val now = study.copy(lines = listOf("# Study", "- Studies at night"))
    val model = NoteViewModel("study", null, Fake { NoteResult.Conflict(now) })
    advanceUntilIdle()
    val done = model.edit(1, "- x")
    advanceUntilIdle()
    assertFalse(done.await())
    assertEquals(now, model.state.value.note)
    assertEquals(NoteProblem.Changed, model.state.value.problem)
  }
}
