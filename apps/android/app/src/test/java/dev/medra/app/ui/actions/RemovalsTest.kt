package dev.medra.app.ui.actions

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import android.content.res.Configuration
import dev.medra.app.settings.RemovalKind
import dev.medra.app.settings.RemovalSettings
import dev.medra.app.settings.RemovalWay
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every kind of removal goes through one plan and one place (ui/actions/Removals.kt): the table below names each kind's
 * way, and every kind is run through it, in English and Spanish words.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class RemovalsTest {
  private val table = mapOf(
    RemovalKind.Conversation to RemovalWay.Undo,
    RemovalKind.App to RemovalWay.Undo,
    RemovalKind.Agent to RemovalWay.Undo,
    RemovalKind.Routine to RemovalWay.Undo,
    RemovalKind.AgentPaused to RemovalWay.Revert,
    RemovalKind.NoteWritten to RemovalWay.Revert,
    RemovalKind.MemoryLine to RemovalWay.Ask,
    RemovalKind.Connection to RemovalWay.Ask,
    RemovalKind.Attachment to RemovalWay.Undo,
    RemovalKind.AppRestored to RemovalWay.Revert,
    RemovalKind.Fact to RemovalWay.Undo,
    RemovalKind.FactKind to RemovalWay.Undo,
    RemovalKind.Note to RemovalWay.Undo,
    RemovalKind.KnownLine to RemovalWay.Undo,
    RemovalKind.Preference to RemovalWay.Undo,
    RemovalKind.ProposalAccepted to RemovalWay.Undo,
    RemovalKind.ProposalRejected to RemovalWay.Undo,
    RemovalKind.Place to RemovalWay.Undo,
  )

  private fun context(language: String): Context {
    val base = ApplicationProvider.getApplicationContext<Context>()
    val config = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
    return base.createConfigurationContext(config)
  }

  @Test
  fun theTableNamesEveryKindAndEachKindGoesTheWayItSays() {
    assertEquals(RemovalKind.entries.toSet(), table.keys)
    table.forEach { (kind, way) -> assertEquals(kind.name, way, removalPlan(kind).way) }
  }

  @Test
  fun everyKindSaysWhatGoesInEnglishAndSpanishAndNamesTheThing() {
    for (language in listOf("en", "es")) {
      val words = context(language)
      for (kind in RemovalKind.entries) {
        val plan = removalPlan(kind)
        val said = words.getString(plan.words, "Agua")
        assertTrue("$language $kind: $said", said.isNotBlank())
        // Every kind but a whole conversation names what it is about.
        if (kind != RemovalKind.Conversation) assertTrue("$language $kind names it: $said", "Agua" in said)
        // What asks first always says what goes with it.
        if (plan.way == RemovalWay.Ask) assertTrue("$language $kind says what goes", plan.detail?.let { words.getString(it) }?.isNotBlank() == true)
      }
    }
  }

  @Test
  fun eachKindIsRemovedOnlyByItsOwnWay() = TestScope(StandardTestDispatcher()).run {
    for (kind in RemovalKind.entries) {
      val removals = Removals(this, RemovalSettings(undoMillis = 1000))
      var hidden = false
      var committed = 0
      var restored = 0
      var reverted = 0
      val removed = removals.remove(kind, "x", null, hide = { hidden = true }, restore = { restored++ }, commit = { committed++; true })
      val made = removals.made(kind, "x", null) { reverted++; true }
      when (table.getValue(kind)) {
        RemovalWay.Undo -> {
          assertNotNull(kind.name, removed)
          assertNull(kind.name, made)
          // It leaves the screen at once and reaches nothing until the Undo is over.
          assertTrue(kind.name, hidden)
          advanceTimeBy(999)
          runCurrent()
          assertEquals(kind.name, 0, committed)
          advanceUntilIdle()
          assertEquals(kind.name, 1, committed)
          assertEquals(kind.name, 0, restored)
          assertFalse("Undo after its time does nothing", removals.undo(removed!!))
        }
        RemovalWay.Revert -> {
          assertNull(kind.name, removed)
          assertNotNull(kind.name, made)
          assertTrue(removals.undo(made!!))
          advanceUntilIdle()
          assertEquals(kind.name, 1, reverted)
        }
        RemovalWay.Ask -> {
          // A kind that asks is never removed without its question.
          assertNull(kind.name, removed)
          assertNull(kind.name, made)
          assertFalse(kind.name, hidden)
        }
      }
      assertTrue(removals.pending.value.isEmpty())
    }
  }

  @Test
  fun undoPutsItBackAndNothingReachesTheServer() = TestScope(StandardTestDispatcher()).run {
    val removals = Removals(this, RemovalSettings(undoMillis = 1000))
    var shown = true
    var committed = false
    val id = removals.remove(RemovalKind.Conversation, "Conversación borrada", null, hide = { shown = false }, restore = { shown = true }, commit = { committed = true; true })!!
    assertFalse(shown)
    assertEquals(listOf("Conversación borrada"), removals.pending.value.map { it.title })
    assertTrue(removals.undo(id))
    advanceUntilIdle()
    assertTrue(shown)
    assertFalse(committed)
    assertTrue(removals.pending.value.isEmpty())
  }

  @Test
  fun aRemovalTheServerRefusesComesBackAndSaysSo() = TestScope(StandardTestDispatcher()).run {
    val removals = Removals(this, RemovalSettings(undoMillis = 10))
    var shown = true
    val failed = ArrayList<RemovalKind>()
    val listening = launch { removals.failures.collect { failed += it } }
    runCurrent()
    removals.remove(RemovalKind.App, "Borraste Agua", null, hide = { shown = false }, restore = { shown = true }, commit = { false })
    advanceUntilIdle()
    assertTrue(shown)
    assertEquals(listOf(RemovalKind.App), failed)
    listening.cancel()
  }

  @Test
  fun whichKindsAskAndWhichRevertAreSettings() {
    val settings = RemovalSettings(asks = setOf(RemovalKind.App), reverts = emptySet())
    assertEquals(RemovalWay.Ask, removalPlan(RemovalKind.App, settings).way)
    assertEquals(RemovalWay.Undo, removalPlan(RemovalKind.Connection, settings).way)
    assertEquals(RemovalWay.Undo, removalPlan(RemovalKind.NoteWritten, settings).way)
  }
}
